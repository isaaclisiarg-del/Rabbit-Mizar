package com.aura.caradeverga

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class AuditRegressionTest {
    private val october = LocalDate.of(2026, 10, 1)
    private val november = october.plusMonths(1)
    private val loan = Loan(1, 1, 100_000, 0, 2, 100_000, 0, october.toString(), november.toString(), "MONTHLY")
    private val items = listOf(Installment(1, 1, 1, 50_000, november.toString()),
        Installment(2, 1, 2, 50_000, november.plusMonths(1).toString()))
    private val ledger = Ledger(listOf(Customer(1, "Isaac")), listOf(loan), items)
    private val extension = LoanMovement(1, 1, MovementType.CAPITAL_EXTENSION, 10_000, november.toString(),
        100_000, 111_000, interestRateBps = 1000, relatedId = 2)

    @Test fun inflationStopsAtCollectionAndStartsAtEachDisbursement() {
        val active = ledger.copy(loans = listOf(loan.copy(totalAmount = 111_000, expectedProfit = 1000)),
            installments = listOf(items.first(), items.last().copy(originalAmount = 61_000)),
            payments = listOf(Payment(1, 1, 50_000, october.toString())), movements = listOf(extension))
        assertEquals(4545L, active.historicalInflationLoss(november, 1000))
        assertEquals(0L, active.monthly(YearMonth.from(november), november).expectedInterest)
        assertEquals(1000L, active.monthly(YearMonth.from(november.plusMonths(1)), november).expectedInterest)
        assertEquals(61_000L, active.pending)
    }

    @Test fun legacyPaymentHistoryInterleavesWithOriginAndNewPayments() {
        val abono = LoanMovement(2, 1, MovementType.PARTIAL_PAYMENT, 10_000, november.toString(),
            100_000, 90_000, createdAt = 2)
        val s = ledger.copy(payments = listOf(Payment(1, 1, 20_000, october.toString(), 1),
            Payment(2, 1, 10_000, november.toString(), 2)), movements = listOf(abono))
        assertEquals(listOf(70_000L, 80_000L, 100_000L), s.history(loan).map { it.newBalance })
        Backup.validate(s, november)
        assertThrows(IllegalArgumentException::class.java) { Backup.validate(s.copy(payments = s.payments.take(1)), november) }
    }

    @Test fun aDueDateTodayHasNoFutureInflation() {
        val s = ledger.copy(payments = listOf(Payment(1, 2, 50_000, november.toString())))
        assertEquals(0L, s.projectedInflationLoss(november, 1000))
    }

    @Test fun aPaidInstallmentCanPredateTheRevisedFirstDueDate() {
        val s = ledger.copy(loans = listOf(loan.copy(firstDueDate = november.plusDays(10).toString())),
            payments = listOf(Payment(1, 1, 50_000, november.toString())))
        Backup.validate(s, november)
    }

    @Test fun backupRejectsRepaymentPredatingItsCapital() {
        val s = ledger.copy(loans = listOf(loan.copy(totalAmount = 111_000, expectedProfit = 1000)),
            installments = listOf(items.first(), items.last().copy(originalAmount = 61_000)),
            movements = listOf(extension), payments = listOf(Payment(1, 1, 50_000, october.toString()),
                Payment(2, 2, 61_000, october.toString())))
        assertThrows(IllegalArgumentException::class.java) { Backup.validate(s, november) }
    }
}
