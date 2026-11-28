package com.aura.caradeverga

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.YearMonth

@Dao
interface LedgerDao {
    @Query("SELECT (SELECT COUNT(*) FROM customers) + (SELECT COUNT(*) FROM loans) + (SELECT COUNT(*) FROM installments) + (SELECT COUNT(*) FROM payments) + (SELECT COUNT(*) FROM plans) + (SELECT COUNT(*) FROM loan_movements) + (SELECT COUNT(*) FROM inflation_rates)")
    fun changes(): Flow<Long>
    @Query("SELECT * FROM customers ORDER BY name COLLATE NOCASE, id") suspend fun customers(): List<Customer>
    @Query("SELECT * FROM loans ORDER BY loanDate DESC, id DESC") suspend fun loans(): List<Loan>
    @Query("SELECT * FROM installments ORDER BY dueDate, loanId, number") suspend fun installments(): List<Installment>
    @Query("SELECT * FROM payments ORDER BY paymentDate, createdAt, id") suspend fun payments(): List<Payment>
    @Query("SELECT * FROM loan_movements ORDER BY date, createdAt, id") suspend fun movements(): List<LoanMovement>
    @Query("SELECT * FROM inflation_rates ORDER BY month") suspend fun inflationRates(): List<MonthlyInflation>
    @Query("SELECT * FROM plans ORDER BY count") suspend fun plans(): List<Plan>
    @Insert suspend fun addCustomer(c: Customer): Long
    @Insert suspend fun addLoan(l: Loan): Long
    @Insert suspend fun addInstallments(items: List<Installment>): List<Long>
    @Insert suspend fun addPayment(p: Payment): Long
    @Insert suspend fun addMovement(m: LoanMovement): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveInflationRate(rate: MonthlyInflation)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun savePlans(items: List<Plan>)
    @Update suspend fun editPayment(payment: Payment)
    @Update suspend fun editMovement(movement: LoanMovement)
    @Update suspend fun editCustomer(c: Customer)
    @Update suspend fun editLoan(l: Loan)
    @Update suspend fun editInstallments(items: List<Installment>)
    @Insert suspend fun addInstallment(item: Installment): Long
    @Query("DELETE FROM installments WHERE id = :id") suspend fun deleteInstallment(id: Long)
    @Query("DELETE FROM customers WHERE id = :id") suspend fun deleteCustomer(id: Long)
    @Query("DELETE FROM loans WHERE id = :id") suspend fun deleteLoan(id: Long)
    @Query("DELETE FROM payments WHERE id = :id") suspend fun deletePayment(id: Long)
    @Query("DELETE FROM loan_movements WHERE id = :id") suspend fun deleteMovement(id: Long)
    @Query("DELETE FROM loan_movements") suspend fun clearMovements()
    @Query("DELETE FROM inflation_rates") suspend fun clearInflationRates()
    @Query("DELETE FROM payments") suspend fun clearPayments()
    @Query("DELETE FROM installments") suspend fun clearInstallments()
    @Query("DELETE FROM loans") suspend fun clearLoans()
    @Query("DELETE FROM customers") suspend fun clearCustomers()
    @Query("DELETE FROM plans") suspend fun clearPlans()
}

@Database(entities = [Customer::class, Loan::class, Installment::class, Payment::class, Plan::class, LoanMovement::class, MonthlyInflation::class], version = 3, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): LedgerDao
    companion object {
        fun open(context: Context, name: String = "caradeverga.db"): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS inflation_rates (`month` TEXT NOT NULL, `rateBps` INTEGER NOT NULL, PRIMARY KEY(`month`))")
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE loans ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE TABLE IF NOT EXISTS loan_movements (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `loanId` INTEGER NOT NULL, `type` TEXT NOT NULL, `amount` INTEGER NOT NULL, `date` TEXT NOT NULL, `previousBalance` INTEGER NOT NULL, `newBalance` INTEGER NOT NULL, `percentBps` INTEGER, `interestRateBps` INTEGER, `notes` TEXT NOT NULL, `relatedId` INTEGER, `createdAt` INTEGER NOT NULL, FOREIGN KEY(`loanId`) REFERENCES `loans`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_movements_loanId` ON `loan_movements` (`loanId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_loan_movements_date` ON `loan_movements` (`date`)")
    }
}

class Repository(val db: AppDatabase) {
    private val dao = db.dao()
    val ledgers: Flow<Ledger> = dao.changes().map { snapshot() }
    suspend fun initialize() = db.withTransaction {
        if (dao.plans().isEmpty()) dao.savePlans((1..4).map { Plan(it, it * 1500) })
    }
    suspend fun snapshot(): Ledger = db.withTransaction {
        Ledger(dao.customers(), dao.loans(), dao.installments(), dao.payments(), dao.plans(), dao.movements(), dao.inflationRates())
    }
    suspend fun saveCustomer(customer: Customer): Long = db.withTransaction {
        val c = customer.copy(name = customer.name.trim(), nickname = customer.nickname.trim(), phone = customer.phone.trim(), notes = customer.notes.trim())
        require(c.name.isNotBlank() && c.name.length <= 120) { "Ingresá un nombre de hasta 120 caracteres." }
        require(c.nickname.length <= 120 && c.phone.length <= 60 && c.notes.length <= 4000) { "El texto es demasiado largo." }
        if (c.id == 0L) dao.addCustomer(c) else {
            require(dao.customers().any { it.id == c.id }) { "El cliente ya no existe." }
            dao.editCustomer(c); c.id
        }
    }
    suspend fun archiveCustomer(id: Long, archived: Boolean) = db.withTransaction {
        val c = dao.customers().firstOrNull { it.id == id } ?: error("El cliente ya no existe.")
        dao.editCustomer(c.copy(archived = archived))
    }
    suspend fun deleteCustomer(id: Long) = db.withTransaction {
        require(dao.loans().none { it.customerId == id }) { "Este cliente tiene historial. Podés archivarlo para conservarlo." }
        dao.deleteCustomer(id)
    }
    suspend fun newLoan(customerId: Long, principal: Long, count: Int, loanDate: LocalDate,
        firstDue: LocalDate, frequency: Frequency, today: LocalDate = LocalDate.now()): Long =
        newLoan(customerId, LoanInput(principal, count, loanDate, firstDue, frequency), today)

    suspend fun newLoan(customerId: Long, input: LoanInput, today: LocalDate = LocalDate.now()): Long = db.withTransaction {
        val c = dao.customers().firstOrNull { it.id == customerId } ?: error("Seleccioná un cliente.")
        require(!c.archived) { "Restaurá al cliente antes de crear un préstamo." }
        val rate = input.agreedRateBps ?: dao.plans().firstOrNull { it.count == input.count }?.rateBps ?: error("Plan no disponible.")
        val quote = input.validate(rate, today)
        val id = dao.addLoan(Loan(customerId = customerId, principal = input.principal, interestRateBps = rate,
            installmentCount = input.count, totalAmount = quote.total, expectedProfit = quote.profit,
            loanDate = input.loanDate.toString(), firstDueDate = input.firstDue.toString(), frequency = input.frequency.name))
        val installmentIds = dao.addInstallments(LoanMath.dates(input.firstDue, input.count, input.frequency).mapIndexed { n, date ->
            Installment(loanId = id, number = n + 1, originalAmount = quote.amounts[n], dueDate = date.toString())
        })
        input.previousPayments.forEach { p ->
            dao.addPayment(Payment(installmentId = installmentIds[p.installmentNumber - 1], amount = p.amount, paymentDate = p.date.toString()))
        }
        id
    }
    suspend fun registerPayment(installmentId: Long, amount: Long, date: LocalDate,
        today: LocalDate = LocalDate.now()): Long = db.withTransaction {
        val s = snapshot()
        val i = s.installmentById[installmentId] ?: error("La cuota ya no existe.")
        val loan = s.loanById.getValue(i.loanId)
        require(amount > 0 && amount <= s.remaining(i)) { "El pago debe ser mayor que cero y no superar ${Money.format(s.remaining(i))}." }
        require(!date.isAfter(today) && !date.isBefore(LocalDate.parse(loan.loanDate))) { "La fecha debe estar entre el préstamo y hoy." }
        val stamp = nextStamp(s, loan.id)
        val id = dao.addPayment(Payment(installmentId = i.id, amount = amount, paymentDate = date.toString(), createdAt = stamp))
        snapshot().allocations
        id
    }
    private fun nextStamp(s: Ledger, loanId: Long): Long = maxOf(System.currentTimeMillis(),
        (s.movementsByLoan[loanId].orEmpty().maxOfOrNull { it.createdAt } ?: 0L) + 1L,
        (s.payments.filter { s.installmentById[it.installmentId]?.loanId == loanId }.maxOfOrNull { it.createdAt } ?: 0L) + 1L)

    suspend fun registerLoanPayment(loanId: Long, amount: Long, date: LocalDate,
        percentBps: Int? = null, notes: String = "", today: LocalDate = LocalDate.now()): Long = db.withTransaction {
        val s = snapshot(); val loan = s.loanById[loanId] ?: error("El préstamo ya no existe.")
        val before = s.balance(loan)
        require(amount > 0 && amount <= before) { "El abono debe ser mayor que cero y no superar ${Money.format(before)}." }
        require(date in LocalDate.parse(loan.loanDate)..today) { "La fecha debe estar entre el préstamo y hoy." }
        require(percentBps == null || percentBps in 1..10_000) { "El porcentaje no es válido." }
        val installments = s.installmentsByLoan[loanId].orEmpty().filter { s.remaining(it) > 0 }
            .sortedWith(compareBy<Installment>({ it.dueDate }, { it.number }))
        val stamp = nextStamp(s, loanId)
        var left = amount
        installments.forEach { i ->
            if (left > 0) {
                val part = minOf(left, s.remaining(i))
                dao.addPayment(Payment(installmentId = i.id, amount = part, paymentDate = date.toString(), createdAt = stamp))
                left -= part
            }
        }
        snapshot().allocations
        check(left == 0L) { "No se pudo asignar el abono al saldo del préstamo." }
        dao.addMovement(LoanMovement(loanId = loanId, type = MovementType.PARTIAL_PAYMENT,
            amount = amount, date = date.toString(), previousBalance = before, newBalance = before - amount,
            percentBps = percentBps ?: Money.fraction(amount, 10_000, before).toInt(), notes = notes.trim(), createdAt = stamp))
    }

    suspend fun extendLoan(loanId: Long, amount: Long, date: LocalDate, rateBps: Int,
        newDueDate: LocalDate?, notes: String = "", today: LocalDate = LocalDate.now()): Long = db.withTransaction {
        val s = snapshot(); val loan = s.loanById[loanId] ?: error("El préstamo ya no existe.")
        require(amount in 1..Money.MAX_PRINCIPAL) { "La ampliación debe ser mayor que cero." }
        require(date in LocalDate.parse(loan.loanDate)..today) { "La fecha de entrega debe estar entre el préstamo y hoy." }
        val extension = LoanMath.quote(amount, rateBps, 1)
        val total = Math.addExact(loan.totalAmount, extension.total)
        val profit = Math.addExact(loan.expectedProfit, extension.profit)
        val before = s.balance(loan)
        val items = s.installmentsByLoan[loanId].orEmpty().sortedBy { it.number }
        val open = items.filter { s.remaining(it) > 0 }.sortedWith(compareBy({ it.dueDate }, { it.number }))
        val due = (newDueDate ?: open.firstOrNull()?.let { LocalDate.parse(it.dueDate) } ?: date.plusMonths(1))
        require(before > 0L) { "El préstamo ya está liquidado." }
        require(newDueDate == null || due >= date) { "El nuevo vencimiento no puede ser anterior a la entrega." }
        val target = open.first()
        dao.editInstallments(listOf(target.copy(originalAmount = Math.addExact(target.originalAmount, extension.total),
            dueDate = newDueDate?.toString() ?: target.dueDate)))
        if (newDueDate != null && newDueDate.toString() != target.dueDate) {
            dao.addMovement(LoanMovement(loanId = loanId, type = MovementType.RESCHEDULED, amount = 0,
                date = date.toString(), previousBalance = before, newBalance = before,
                notes = "Cuota ${target.number}: ${displayDate(target.dueDate)} → ${displayDate(newDueDate.toString())}"))
        }
        dao.editLoan(loan.copy(totalAmount = total, expectedProfit = profit,
            installmentCount = maxOf(loan.installmentCount, items.size)))
        val stamp = nextStamp(s, loanId)
        dao.addMovement(LoanMovement(loanId = loanId, type = MovementType.CAPITAL_EXTENSION, amount = amount,
            date = date.toString(), previousBalance = before, newBalance = Math.addExact(before, extension.total),
            interestRateBps = rateBps, notes = notes.trim(), relatedId = target.id, createdAt = stamp))
    }

    suspend fun editLoan(loanId: Long, customerName: String, principal: Long, rateBps: Int,
        count: Int, loanDate: LocalDate, firstDue: LocalDate, frequency: Frequency,
        notes: String, today: LocalDate = LocalDate.now()) = db.withTransaction {
        val s = snapshot(); val old = s.loanById[loanId] ?: error("El préstamo ya no existe.")
        val customer = s.customerById[old.customerId] ?: error("El cliente ya no existe.")
        require(customerName.isNotBlank() && customerName.trim().length <= 120) { "Ingresá el nombre del prestatario." }
        require(notes.length <= 4000) { "Las observaciones no pueden superar 4.000 caracteres." }
        require(loanDate <= today && firstDue >= loanDate) { "Revisá las fechas del préstamo." }
        val quote = LoanMath.quote(principal, rateBps, count)
        val extensions = s.movementsByLoan[loanId].orEmpty().filter { it.type == MovementType.CAPITAL_EXTENSION }
        val extensionTotal = extensions.fold(0L) { acc, m -> Math.addExact(acc, LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1).total) }
        val extensionProfit = extensions.fold(0L) { acc, m -> Math.addExact(acc, LoanMath.quote(m.amount, m.interestRateBps ?: 0, 1).profit) }
        val revisedTotal = Math.addExact(quote.total, extensionTotal)
        val items = s.installmentsByLoan[loanId].orEmpty().sortedBy { it.number }
        val historicalPaid = items.associate { it.number to s.paid(it) }
        val paymentsForLoan = s.payments.filter { s.installmentById[it.installmentId]?.loanId == loanId }
        require(paymentsForLoan.all { LocalDate.parse(it.paymentDate) >= loanDate }) { "La fecha inicial no puede quedar después de pagos históricos." }
        require(extensions.all { it.date >= loanDate.toString() }) { "La fecha inicial debe preceder a las ampliaciones." }
        val requote = principal != old.principal || rateBps != old.interestRateBps || count != old.installmentCount
        val revisedAmounts = if (requote) quote.amounts.toMutableList().apply {
            extensions.forEach { extension ->
                val target = s.installmentById[extension.relatedId]?.number ?: error("Cuota de ampliación inexistente.")
                require(target <= count) { "La cuota $target contiene una ampliación. Conservá esa cuota en el plan." }
                this[target - 1] += LoanMath.quote(extension.amount, extension.interestRateBps ?: 0, 1).total
            }
        } else items.map { it.originalAmount }.toMutableList()
        val changeDates = firstDue.toString() != old.firstDueDate || frequency.name != old.frequency

        require(items.filter { it.number <= count }.all { historicalPaid.getValue(it.number) <= revisedAmounts[it.number - 1] }) {
            "El nuevo plan dejaría un pago histórico por encima del monto de su cuota. Ajustá el capital o la cantidad de cuotas."
        }
        require(items.filter { it.number > count }.all { s.paid(it) == 0L }) { "No podés reducir cuotas que ya tienen pagos." }
        dao.editCustomer(customer.copy(name = customerName.trim()))
        dao.editLoan(old.copy(principal = principal, interestRateBps = rateBps, installmentCount = count,
            totalAmount = revisedTotal, expectedProfit = Math.addExact(quote.profit, extensionProfit), loanDate = loanDate.toString(),
            firstDueDate = firstDue.toString(), frequency = frequency.name, notes = notes.trim()))
        val existingByNumber = items.associateBy { it.number }
        val dates = LoanMath.dates(firstDue, count, frequency)
        val updated = (1..count).map { n ->
            val existing = existingByNumber[n]
            if (existing != null) existing.copy(originalAmount = revisedAmounts[n - 1],
                dueDate = if (!changeDates || s.paid(existing) > 0) existing.dueDate else dates[n - 1].toString())
            else Installment(loanId = loanId, number = n, originalAmount = revisedAmounts[n - 1], dueDate = dates[n - 1].toString())
        }
        // Preserve rows with payment history; remove only unused future installments beyond the new plan.
        require(updated.all { it.dueDate >= loanDate.toString() }) { "Hay vencimientos anteriores a la nueva fecha inicial." }
        val retained = updated.filter { it.id != 0L }
        if (retained.isNotEmpty()) dao.editInstallments(retained)
        updated.filter { it.id == 0L }.forEach { dao.addInstallment(it) }
        items.filter { it.number > count }.forEach { dao.deleteInstallment(it.id) }
        snapshot().allocations
        val movementType = if (firstDue.toString() != old.firstDueDate || frequency.name != old.frequency) MovementType.RESCHEDULED else MovementType.CONDITIONS_EDITED
        val stamp = nextStamp(s, loanId)
        dao.addMovement(LoanMovement(loanId = loanId, type = movementType,
            amount = principal - old.principal, date = today.toString(), previousBalance = s.balance(old),
            newBalance = revisedTotal - paymentsForLoan.sumOf { it.amount },
            interestRateBps = rateBps, notes = "Condiciones modificadas. ${notes.trim()}".take(4000), createdAt = stamp))
    }

    suspend fun correctMovement(loanId: Long, id: Long, amount: Long, date: LocalDate, rate: Int, notes: String,
        today: LocalDate = LocalDate.now()) = db.withTransaction {
        val s = snapshot()
        val loan = s.loanById.getValue(loanId)
        require(date in LocalDate.parse(loan.loanDate)..today) { "La fecha debe estar entre el préstamo y hoy." }
        val original = if (id < 0) s.history(loan).single { it.id == id } else s.movementsByLoan[loanId].orEmpty().single { it.id == id }
        val before = s.balance(loan)
        when (original.type) {
            MovementType.CAPITAL_EXTENSION -> {
                val old = LoanMath.quote(original.amount, original.interestRateBps ?: 0, 1)
                val revised = LoanMath.quote(amount, rate, 1)
                val item = s.installmentById.getValue(requireNotNull(original.relatedId))
                val newAmount = Math.addExact(item.originalAmount - old.total, revised.total)
                require(newAmount >= s.paid(item)) { "La corrección dejaría pagos superiores al importe de la cuota." }
                dao.editInstallments(listOf(item.copy(originalAmount = newAmount)))
                dao.editLoan(loan.copy(totalAmount = Math.addExact(loan.totalAmount - old.total, revised.total),
                    expectedProfit = Math.addExact(loan.expectedProfit - old.profit, revised.profit)))
                dao.editMovement(original.copy(amount = amount, date = date.toString(), notes = notes.trim(),
                    interestRateBps = rate, newBalance = Math.addExact(original.previousBalance, revised.total)))
            }
            "PAYMENT" -> {
                val p = s.payments.single { it.id == -id }
                val i = s.installmentById.getValue(p.installmentId)
                require(amount in 1..(s.remaining(i) + p.amount)) { "El pago supera el importe disponible de la cuota." }
                dao.editPayment(p.copy(amount = amount, paymentDate = date.toString()))
            }
            MovementType.PARTIAL_PAYMENT -> {
                val parts = s.payments.filter { s.installmentById[it.installmentId]?.loanId == loanId && it.createdAt == original.createdAt }
                require(parts.sumOf { it.amount } == original.amount) { "El detalle del abono es inconsistente." }
                if (amount == original.amount) {
                    parts.forEach { dao.editPayment(it.copy(paymentDate = date.toString())) }
                    dao.editMovement(original.copy(date = date.toString(), notes = notes.trim()))
                } else {
                    parts.forEach { dao.deletePayment(it.id) }
                    dao.deleteMovement(id)
                    registerLoanPayment(loanId, amount, date, notes = notes, today = today)
                }
            }
            else -> error("Este movimiento se corrige desde las condiciones del préstamo.")
        }
        val revised = snapshot()
        revised.allocations
        dao.addMovement(LoanMovement(loanId = loanId, type = MovementType.CORRECTION, amount = amount,
            date = today.toString(), previousBalance = before, newBalance = revised.balance(revised.loanById.getValue(loanId)),
            relatedId = id, notes = "Corrección #$id · ${displayDate(original.date)} · ${Money.format(original.amount)} → ${displayDate(date.toString())} · ${Money.format(amount)}. ${original.notes}".take(4000)))
    }

    suspend fun reschedule(id: Long, changes: Map<Long, LocalDate>, today: LocalDate) = db.withTransaction {
        val s = snapshot()
        val loan = s.loanById.getValue(id)
        val updates = changes.map { (key, date) ->
            val item = s.installmentById.getValue(key)
            require(item.loanId == id && s.remaining(item) > 0 && date >= LocalDate.parse(loan.loanDate)) { "Revisá las fechas de las cuotas pendientes." }
            item.copy(dueDate = date.toString())
        }
        require(updates.isNotEmpty()) { "Elegí una nueva fecha de vencimiento." }
        dao.editInstallments(updates)
        val first = updates.find { it.number == 1 }
        if (first != null) dao.editLoan(loan.copy(firstDueDate = first.dueDate))
        dao.addMovement(LoanMovement(loanId = id, type = MovementType.RESCHEDULED, amount = 0, date = today.toString(),
            previousBalance = s.balance(loan), newBalance = s.balance(loan),
            notes = updates.joinToString("\n") { "Cuota ${it.number}: ${displayDate(s.installmentById.getValue(it.id).dueDate)} → ${displayDate(it.dueDate)}" }))
    }
    suspend fun deleteMovement(id: Long) = db.withTransaction {
        val s = snapshot(); val movement = s.movements.firstOrNull { it.id == id } ?: error("El movimiento ya no existe.")
        val loan = s.loanById.getValue(movement.loanId)
        if (movement.type == MovementType.CAPITAL_EXTENSION) {
            val ext = LoanMath.quote(movement.amount, movement.interestRateBps ?: 0, 1)
            val items = s.installmentsByLoan[loan.id].orEmpty().sortedWith(compareBy({ it.dueDate }, { it.number }))
            val open = movement.relatedId?.let(s.installmentById::get)
                ?: items.firstOrNull { s.remaining(it) > 0L } ?: error("No se pudo localizar la cuota de la ampliación.")
            val reduced = open.originalAmount - ext.total
            require(reduced >= s.paid(open)) { "No se puede revertir: la ampliación ya fue absorbida por pagos." }
            dao.editInstallments(listOf(open.copy(originalAmount = reduced)))
            dao.editLoan(loan.copy(totalAmount = loan.totalAmount - ext.total, expectedProfit = loan.expectedProfit - ext.profit,
                installmentCount = items.size))
            dao.addMovement(LoanMovement(loanId = loan.id, type = MovementType.CORRECTION, amount = movement.amount,
                date = LocalDate.now().toString(), previousBalance = s.balance(loan), newBalance = s.balance(loan) - ext.total,
                notes = "Reversión de ampliación #${movement.id}"))
            dao.deleteMovement(movement.id)
            snapshot().allocations
            return@withTransaction
        }
        require(movement.type == MovementType.PARTIAL_PAYMENT) { "Este tipo de movimiento no se puede quitar desde aquí." }
        val payments = s.payments.filter { s.installmentById[it.installmentId]?.loanId == loan.id && it.paymentDate == movement.date && it.createdAt == movement.createdAt }
        require(payments.sumOf { it.amount } == movement.amount) { "No se pudieron identificar con seguridad los pagos de este abono." }
        payments.forEach { dao.deletePayment(it.id) }
        dao.addMovement(LoanMovement(loanId = loan.id, type = MovementType.CORRECTION, amount = movement.amount,
            date = LocalDate.now().toString(), previousBalance = s.balance(loan), newBalance = s.balance(loan) + movement.amount,
            notes = "Reversión del movimiento #${movement.id}"))
        dao.deleteMovement(movement.id)
    }
    suspend fun deletePayment(id: Long) = db.withTransaction {
        val s = snapshot(); val payment = s.payments.firstOrNull { it.id == id } ?: error("El pago ya no existe.")
        val installment = s.installmentById.getValue(payment.installmentId)
        val loan = s.loanById.getValue(installment.loanId)
        val before = s.balance(loan)
        require(s.movementsByLoan[loan.id].orEmpty().none { it.type == MovementType.PARTIAL_PAYMENT && it.createdAt == payment.createdAt }) {
            "Corregí el abono completo desde el historial del préstamo."
        }
        dao.deletePayment(id)
        dao.addMovement(LoanMovement(loanId = loan.id, type = MovementType.CORRECTION, amount = payment.amount,
            date = LocalDate.now().toString(), previousBalance = before, newBalance = before + payment.amount,
            relatedId = payment.id, notes = "Pago histórico eliminado · ${displayDate(payment.paymentDate)}"))
    }
    suspend fun deleteLoan(id: Long) = dao.deleteLoan(id)
    suspend fun updatePlans(plans: List<Plan>) = db.withTransaction {
        require(plans.map { it.count }.sorted() == listOf(1, 2, 3, 4) && plans.all { it.rateBps in 0..100_000 }) { "Planes inválidos." }
        dao.savePlans(plans)
    }
    suspend fun updateInflationRate(month: YearMonth, rateBps: Int) = db.withTransaction {
        require(rateBps in 0..100_000) { "La inflación debe estar entre 0 y 1.000 %." }
        dao.saveInflationRate(MonthlyInflation(month.toString(), rateBps))
    }
    suspend fun restore(ledger: Ledger, today: LocalDate = LocalDate.now()) {
        Backup.validate(ledger, today)
        db.withTransaction {
            dao.clearPayments(); dao.clearInstallments(); dao.clearLoans(); dao.clearCustomers(); dao.clearPlans(); dao.clearInflationRates()
            ledger.customers.forEach { dao.addCustomer(it) }
            ledger.loans.forEach { dao.addLoan(it) }
            dao.addInstallments(ledger.installments)
            ledger.payments.forEach { dao.addPayment(it) }
            ledger.movements.forEach { dao.addMovement(it) }
            dao.savePlans(ledger.plans)
            ledger.inflationRates.forEach { dao.saveInflationRate(it) }
        }
    }
    suspend fun loadDemo(today: LocalDate = LocalDate.now()) = db.withTransaction {
        require(dao.customers().isEmpty() && dao.loans().isEmpty()) { "Los ejemplos solo se pueden cargar en una base vacía." }
        initialize()
        val isaac = saveCustomer(Customer(name = "Isaac", notes = "Cliente de ejemplo: dos préstamos independientes."))
        val first = newLoan(isaac, 200_000, 2, today.minusMonths(1), today.minusDays(20), Frequency.MONTHLY, today)
        val second = newLoan(isaac, 100_000, 4, today.minusDays(10), today, Frequency.MONTHLY, today)
        val a = snapshot().installmentsByLoan.getValue(first).sortedBy { it.number }
        registerPayment(a[0].id, a[0].originalAmount, today.minusDays(20), today)
        val b = snapshot().installmentsByLoan.getValue(second).sortedBy { it.number }
        registerPayment(b[0].id, 15_000, today, today)
        val pedro = saveCustomer(Customer(name = "Pedro", notes = "Ejemplo de una cuota vencida."))
        newLoan(pedro, 50_000, 1, today.minusDays(15), today.minusDays(3), Frequency.MONTHLY, today)
    }
}
