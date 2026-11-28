package com.aura.caradeverga

import androidx.room.*
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@Entity(tableName = "customers")
data class Customer(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val nickname: String = "", val phone: String = "", val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(), val archived: Boolean = false) {
    val displayName: String get() = listOf(name, nickname).filter { it.isNotBlank() }.joinToString(" · ")
}

@Entity(tableName = "loans", foreignKeys = [ForeignKey(entity = Customer::class,
    parentColumns = ["id"], childColumns = ["customerId"], onDelete = ForeignKey.RESTRICT)],
    indices = [Index("customerId")])
data class Loan(@PrimaryKey(autoGenerate = true) val id: Long = 0, val customerId: Long,
    val principal: Long, val interestRateBps: Int, val installmentCount: Int,
    val totalAmount: Long, val expectedProfit: Long, val loanDate: String,
    val firstDueDate: String, val frequency: String,
    val createdAt: Long = System.currentTimeMillis(), @ColumnInfo(defaultValue = "''") val notes: String = "")

@Entity(tableName = "installments", foreignKeys = [ForeignKey(entity = Loan::class,
    parentColumns = ["id"], childColumns = ["loanId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["loanId", "number"], unique = true), Index("dueDate")])
data class Installment(@PrimaryKey(autoGenerate = true) val id: Long = 0, val loanId: Long,
    val number: Int, val originalAmount: Long, val dueDate: String)

@Entity(tableName = "payments", foreignKeys = [ForeignKey(entity = Installment::class,
    parentColumns = ["id"], childColumns = ["installmentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("installmentId"), Index("paymentDate")])
data class Payment(@PrimaryKey(autoGenerate = true) val id: Long = 0, val installmentId: Long,
    val amount: Long, val paymentDate: String, val createdAt: Long = System.currentTimeMillis())

@Entity(tableName = "loan_movements", foreignKeys = [ForeignKey(entity = Loan::class,
    parentColumns = ["id"], childColumns = ["loanId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("loanId"), Index("date")])
data class LoanMovement(@PrimaryKey(autoGenerate = true) val id: Long = 0, val loanId: Long,
    val type: String, val amount: Long, val date: String, val previousBalance: Long,
    val newBalance: Long, val percentBps: Int? = null, val interestRateBps: Int? = null,
    val notes: String = "", val relatedId: Long? = null,
    val createdAt: Long = System.currentTimeMillis())

object MovementType {
    const val PARTIAL_PAYMENT = "PARTIAL_PAYMENT"
    const val CAPITAL_EXTENSION = "CAPITAL_EXTENSION"
    const val CONDITIONS_EDITED = "CONDITIONS_EDITED"
    const val RESCHEDULED = "RESCHEDULED"
    const val CORRECTION = "CORRECTION"
}

@Entity(tableName = "plans")
data class Plan(@PrimaryKey val count: Int, val rateBps: Int)

@Entity(tableName = "inflation_rates")
data class MonthlyInflation(@PrimaryKey val month: String, val rateBps: Int)

// Form input only. Historical payments become ordinary payment movements on save.
data class PreviousPayment(val installmentNumber: Int, val amount: Long, val date: LocalDate)
data class LoanInput(val principal: Long, val count: Int, val loanDate: LocalDate,
    val firstDue: LocalDate, val frequency: Frequency, val agreedRateBps: Int? = null,
    val previousPayments: List<PreviousPayment> = emptyList()) {
    fun validate(rateBps: Int, today: LocalDate): LoanMath.Quote {
        require(loanDate <= today) { "La fecha del préstamo no puede ser futura." }
        require(firstDue >= loanDate) { "La primera cuota no puede vencer antes del préstamo." }
        require(loanDate.year in 1900..2200 && firstDue.year in 1900..2200) { "Revisá las fechas." }
        val quote = LoanMath.quote(principal, rateBps, count)
        val paid = LongArray(count)
        previousPayments.forEach { p ->
            require(p.installmentNumber in 1..count) { "Un pago anterior pertenece a una cuota que ya no está en el plan." }
            val index = p.installmentNumber - 1
            require(p.amount > 0 && p.amount <= quote.amounts[index] - paid[index]) {
                "Los pagos anteriores de la cuota ${p.installmentNumber} superan su monto o no son válidos."
            }
            require(p.date in loanDate..today) { "La fecha de cada pago debe estar entre el préstamo y hoy." }
            paid[index] += p.amount
        }
        return quote
    }
}

enum class Frequency(val label: String) { WEEKLY("Semanal"), BIWEEKLY("Quincenal · 15 días"), MONTHLY("Mensual") }
enum class InstallmentStatus(val label: String) { PENDING("Pendiente"), PAID("Pagada"), PARTIAL("Parcial"), OVERDUE("Vencida") }

object Money {
    const val MAX_PRINCIPAL = 1_000_000_000_000L
    fun format(amount: Long): String = "$ " + NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-AR")).format(amount)
    fun parse(text: String): Long {
        val value = text.trim().removePrefix("$").trim().replace(" ", "")
        require(value.matches(Regex("(?:[0-9]+|[0-9]{1,3}(?:\\.[0-9]{3})+)"))) { "Ingresá pesos enteros, por ejemplo 100000 o 100.000." }
        return value.replace(".", "").toLongOrNull()?.also { require(it > 0) { "El monto debe ser mayor que cero." } }
            ?: throw IllegalArgumentException("El monto es demasiado grande.")
    }
    fun rate(value: Int): String = BigDecimal(value).movePointLeft(2).stripTrailingZeros().toPlainString().replace('.', ',') + " %"
    fun parseRate(text: String): Int {
        val s = text.trim().replace(',', '.')
        require(s.matches(Regex("[0-9]{1,4}(?:\\.[0-9]{1,2})?"))) { "Usá un porcentaje con hasta dos decimales." }
        return BigDecimal(s).movePointRight(2).intValueExact().also { require(it in 0..100_000) { "El porcentaje debe estar entre 0 y 1.000 %." } }
    }
    fun fraction(amount: Long, numerator: Long, denominator: Long): Long {
        val value = BigInteger.valueOf(amount).multiply(BigInteger.valueOf(numerator)).divide(BigInteger.valueOf(denominator))
        if (value.bitLength() > 63) throw ArithmeticException("El importe excede el límite admitido.")
        return value.toLong() // Exact after the range check; also available on Android 8–11.
    }
}

object LoanMath {
    data class Quote(val total: Long, val profit: Long, val amounts: List<Long>)
    fun quote(principal: Long, rateBps: Int, count: Int): Quote {
        require(principal in 1..Money.MAX_PRINCIPAL) { "El capital debe estar entre $ 1 y ${Money.format(Money.MAX_PRINCIPAL)}." }
        require(rateBps in 0..100_000 && count in 1..100) { "Plan de cuotas inválido." }
        // Any fraction of a peso rounds up once, before splitting installments.
        val interest = BigDecimal(principal).multiply(BigDecimal(rateBps)).divide(BigDecimal(10_000), 0, RoundingMode.CEILING).longValueExact()
        val total = Math.addExact(principal, interest)
        require(total >= count) { "El total debe permitir al menos un peso por cuota." }
        val base = total / count
        return Quote(total, interest, List(count) { if (it == count - 1) total - base * (count - 1) else base })
    }
    fun dates(first: LocalDate, count: Int, frequency: Frequency): List<LocalDate> = List(count) {
        when (frequency) {
            Frequency.WEEKLY -> first.plusWeeks(it.toLong())
            Frequency.BIWEEKLY -> first.plusDays(15L * it)
            Frequency.MONTHLY -> first.plusMonths(it.toLong()) // Always anchor to the original date.
        }
    }
}

data class Allocation(val payment: Payment, val principal: Long, val interest: Long)
data class MonthlySummary(val lent: Long, val scheduled: Long, val expectedInterest: Long,
    val collected: Long, val recovered: Long, val interestCollected: Long, val pending: Long, val overdue: Long)

data class CustomerLoanAmounts(val originalCapital: Long, val agreedInterest: Long,
    val agreedTotal: Long, val pending: Long)

data class Ledger(val customers: List<Customer> = emptyList(), val loans: List<Loan> = emptyList(),
    val installments: List<Installment> = emptyList(), val payments: List<Payment> = emptyList(),
    val plans: List<Plan> = (1..4).map { Plan(it, it * 1500) },
    val movements: List<LoanMovement> = emptyList(), val inflationRates: List<MonthlyInflation> = emptyList()) {
    val customerById by lazy { customers.associateBy { it.id } }
    val loanById by lazy { loans.associateBy { it.id } }
    val installmentById by lazy { installments.associateBy { it.id } }
    val paymentsByInstallment by lazy { payments.groupBy { it.installmentId } }
    val movementsByLoan by lazy { movements.groupBy { it.loanId } }
    val inflationByMonth by lazy { inflationRates.associateBy { it.month } }
    val installmentsByLoan by lazy { installments.groupBy { it.loanId } }
    val loansByCustomer by lazy { loans.groupBy { it.customerId } }
    fun paid(i: Installment): Long = paymentsByInstallment[i.id].orEmpty().sumOf { it.amount }
    fun remaining(i: Installment): Long = i.originalAmount - paid(i)
    fun balance(l: Loan): Long = installmentsByLoan[l.id].orEmpty().sumOf { remaining(it) }
    fun debt(c: Customer): Long = loansByCustomer[c.id].orEmpty().sumOf { balance(it) }
    // Display only: original amounts for contracts that still have outstanding installments.
    // This must never replace debt(), which is the actual receivable after payments.
    fun activeLoanAmounts(c: Customer): CustomerLoanAmounts {
        val activeLoans = loansByCustomer[c.id].orEmpty().filter { balance(it) > 0L }
        return CustomerLoanAmounts(
            originalCapital = activeLoans.sumOf { it.principal + movementsByLoan[it.id].orEmpty().filter { m -> m.type == MovementType.CAPITAL_EXTENSION }.sumOf { m -> m.amount } },
            agreedInterest = activeLoans.sumOf { it.expectedProfit },
            agreedTotal = activeLoans.sumOf { it.totalAmount },
            pending = activeLoans.sumOf { balance(it) }
        )
    }
    fun active(c: Customer): Int = loansByCustomer[c.id].orEmpty().count { balance(it) > 0 }
    fun customerInstallments(c: Customer): List<Installment> = loansByCustomer[c.id].orEmpty().flatMap { installmentsByLoan[it.id].orEmpty() }
    fun next(c: Customer): Installment? = customerInstallments(c).filter { remaining(it) > 0 }.minWithOrNull(compareBy({ it.dueDate }, { it.id }))
    fun overdue(i: Installment, today: LocalDate): Boolean = remaining(i) > 0 && LocalDate.parse(i.dueDate) < today
    fun overdue(c: Customer, today: LocalDate): Long = customerInstallments(c).filter { overdue(it, today) }.sumOf { remaining(it) }
    fun status(i: Installment, today: LocalDate): InstallmentStatus = when {
        remaining(i) == 0L -> InstallmentStatus.PAID
        overdue(i, today) -> InstallmentStatus.OVERDUE
        paid(i) > 0L -> InstallmentStatus.PARTIAL
        else -> InstallmentStatus.PENDING
    }
    fun completionDate(i: Installment): String? = if (remaining(i) == 0L) paymentsByInstallment[i.id].orEmpty().maxOfOrNull { it.paymentDate } else null
    private data class Exposure(val amount: Long, val start: String, val end: String?)
    private data class Recovery(val allocations: List<Allocation>, val exposures: List<Exposure>)
    val allocations: List<Allocation> get() = recovery.allocations
    private val recovery by lazy {
        val exposures = mutableListOf<Exposure>()
        data class Tranche(val activation: String, val activationAt: Long, val total: Long, val profit: Long)
        val cumulative = mutableMapOf<Pair<Long, Int>, Long>()
        val tranches = loans.associate { loan ->
            val extensions = movementsByLoan[loan.id].orEmpty().filter { it.type == MovementType.CAPITAL_EXTENSION }
            val extraTotal = extensions.fold(0L) { a, m -> Math.addExact(a, LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1).total) }
            val extraProfit = extensions.fold(0L) { a, m -> Math.addExact(a, LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1).profit) }
            loan.id to (listOf(Tranche(loan.loanDate, 0L, loan.totalAmount - extraTotal, loan.expectedProfit - extraProfit)) +
                extensions.sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id })).map { m ->
                    val q = LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1)
                    Tranche(m.date, m.createdAt, q.total, q.profit)
                })
        }
        val assigned = payments.sortedWith(compareBy({ it.paymentDate }, { it.createdAt }, { it.id })).map { p ->
            val loan = loanById.getValue(installmentById.getValue(p.installmentId).loanId)
            var left = p.amount
            var interestTotal = 0L
            tranches.getValue(loan.id).forEachIndexed { index, tranche ->
                if (left > 0 && (tranche.activation < p.paymentDate || tranche.activation == p.paymentDate && tranche.activationAt <= p.createdAt) && tranche.total > 0) {
                    val before = cumulative[loan.id to index] ?: 0L
                    val amount = minOf(left, tranche.total - before)
                    if (amount > 0) {
                        exposures += Exposure(amount, tranche.activation, p.paymentDate)
                        val after = before + amount
                        interestTotal = Math.addExact(interestTotal,
                            Money.fraction(after, tranche.profit, tranche.total) - Money.fraction(before, tranche.profit, tranche.total))
                        cumulative[loan.id to index] = after
                        left -= amount
                    }
                }
            }
            require(left == 0L) { "Un pago está fechado antes del capital al que se aplicó." }
            Allocation(p, p.amount - interestTotal, interestTotal)
        }
        tranches.forEach { (loanId, parts) ->
            parts.forEachIndexed { index, part ->
                val outstanding = part.total - (cumulative[loanId to index] ?: 0L)
                if (outstanding > 0) exposures += Exposure(outstanding, part.activation, null)
            }
        }
        Recovery(assigned, exposures)
    }
    val pending: Long get() = installments.sumOf { remaining(it) }
    val interestPending: Long get() = loans.sumOf { it.expectedProfit } - allocations.sumOf { it.interest }
    val principalPending: Long get() = loans.sumOf { it.principal + movementsByLoan[it.id].orEmpty().filter { m -> m.type == MovementType.CAPITAL_EXTENSION }.sumOf { m -> m.amount } } - allocations.sumOf { it.principal }
    fun monthly(month: YearMonth, today: LocalDate): MonthlySummary {
        val selected = installments.filter { YearMonth.from(LocalDate.parse(it.dueDate)) == month }
        val collected = allocations.filter { YearMonth.from(LocalDate.parse(it.payment.paymentDate)) == month }
        val expectedById = mutableMapOf<Long, Long>()
        loans.forEach { l ->
            val extensions = movementsByLoan[l.id].orEmpty().filter { it.type == MovementType.CAPITAL_EXTENSION }
                .groupBy { it.relatedId }.mapValues { (_, movements) ->
                    movements.map { LoanMath.quote(it.amount, it.interestRateBps ?: 0, 1) }
                }
            val base = LoanMath.quote(l.principal, l.interestRateBps, 1)
            val items = installmentsByLoan[l.id].orEmpty().sortedBy { it.number }
            val hasOriginalDistribution = items.all { i ->
                i.originalAmount >= extensions[i.id].orEmpty().sumOf { it.total }
            }
            var sum = 0L
            items.forEach { i ->
                val extras = extensions[i.id].orEmpty()
                val amount = if (hasOriginalDistribution) i.originalAmount - extras.sumOf { it.total } else i.originalAmount
                val total = if (hasOriginalDistribution) base.total else l.totalAmount
                val profit = if (hasOriginalDistribution) base.profit else l.expectedProfit
                val next = sum + amount
                expectedById[i.id] = Money.fraction(next, profit, total) - Money.fraction(sum, profit, total) +
                    if (hasOriginalDistribution) extras.sumOf { it.profit } else 0L
                sum = next
            }
        }
        val lentInitially = loans.filter { YearMonth.from(LocalDate.parse(it.loanDate)) == month }.sumOf { it.principal }
        val lentAsExtensions = movements.filter { it.type == MovementType.CAPITAL_EXTENSION && YearMonth.from(LocalDate.parse(it.date)) == month }.sumOf { it.amount }
        return MonthlySummary(lentInitially + lentAsExtensions,
            selected.sumOf { it.originalAmount }, selected.sumOf { expectedById.getValue(it.id) },
            collected.sumOf { it.payment.amount }, collected.sumOf { it.principal }, collected.sumOf { it.interest },
            selected.sumOf { remaining(it) }, selected.filter { overdue(it, today) }.sumOf { remaining(it) })
    }
    fun history(loan: Loan): List<LoanMovement> {
        val records = movementsByLoan[loan.id].orEmpty()
        val groups = records.filter { it.type == MovementType.PARTIAL_PAYMENT }.map { it.createdAt }.toSet()
        val individual = payments.filter { installmentById[it.installmentId]?.loanId == loan.id && it.createdAt !in groups }
            .map { LoanMovement(-it.id, loan.id, "PAYMENT", it.amount, it.paymentDate, 0, 0,
                notes = "Cuota ${installmentById.getValue(it.installmentId).number}", createdAt = it.createdAt) }
        val changes = records.filter { it.type == MovementType.CONDITIONS_EDITED || it.type == MovementType.RESCHEDULED }
        val initial = LoanMath.quote(loan.principal, loan.interestRateBps, 1).total - changes.sumOf { it.newBalance - it.previousBalance }
        val origin = LoanMovement(0, loan.id, "INITIAL", initial, loan.loanDate, 0, initial, createdAt = 0)
        var running = 0L
        return (records + individual + origin).sortedWith(compareBy({ it.date }, { it.createdAt }, { it.id })).map { m ->
            if (m.type == MovementType.CORRECTION) m else {
                val change = when (m.type) {
                    "INITIAL" -> initial
                    "PAYMENT", MovementType.PARTIAL_PAYMENT -> -m.amount
                    MovementType.CAPITAL_EXTENSION -> LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1).total
                    else -> m.newBalance - m.previousBalance
                }
                val before = running
                running += change
                m.copy(previousBalance = before, newBalance = running)
            }
        }.asReversed()
    }
    fun projectedInflationLoss(today: LocalDate, fallbackRateBps: Int): Long = installments
        .filter { remaining(it) > 0L }
        .sumOf { item ->
            val due = LocalDate.parse(item.dueDate)
            InflationMath.loss(remaining(item), today, if (due >= today) due else today.plusMonths(1), inflationByMonth, fallbackRateBps)
        }
    fun historicalInflationLoss(today: LocalDate, fallbackRateBps: Int): Long =
        recovery.exposures.sumOf { exposure ->
            InflationMath.loss(exposure.amount, LocalDate.parse(exposure.start),
                exposure.end?.let(LocalDate::parse) ?: today, inflationByMonth, fallbackRateBps)
        }

}

object InflationMath {
    fun loss(amount: Long, from: LocalDate, until: LocalDate,
        rates: Map<String, MonthlyInflation>, fallbackRateBps: Int): Long {
        require(amount >= 0 && fallbackRateBps in 0..100_000)
        if (until <= from || amount == 0L) return 0L
        var cursor = from
        var realValue = BigDecimal(amount)
        while (cursor < until) {
            val month = YearMonth.from(cursor)
            val boundary = minOf(until, month.plusMonths(1).atDay(1))
            val days = ChronoUnit.DAYS.between(cursor, boundary)
            val bps = rates[month.toString()]?.rateBps ?: fallbackRateBps
            require(bps in 0..100_000)
            val portion = BigDecimal(bps).multiply(BigDecimal(days))
                .divide(BigDecimal(10_000L * month.lengthOfMonth()), 16, RoundingMode.HALF_UP)
            realValue = realValue.divide(BigDecimal.ONE.add(portion), 16, RoundingMode.HALF_UP)
            cursor = boundary
        }
        return (BigDecimal(amount).subtract(realValue)).setScale(0, RoundingMode.HALF_UP).longValueExact().coerceAtLeast(0L)
    }
}

fun displayDate(iso: String): String = LocalDate.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
