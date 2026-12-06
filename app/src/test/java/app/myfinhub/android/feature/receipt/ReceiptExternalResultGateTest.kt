package app.myfinhub.android.feature.receipt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptExternalResultGateTest {
    @Test fun delayedResultCannotClaimNewRequestEvenAfterOwnerExit() {
        val gate = ReceiptExternalResultGate()
        val old = Any()
        val next = Any()
        assertTrue(gate.begin(ReceiptExternalKind.PICKER, old))
        assertFalse(gate.begin(ReceiptExternalKind.PICKER, next))
        assertFalse(gate.begin(ReceiptExternalKind.CAMERA, next))
        assertFalse(gate.consume(ReceiptExternalKind.CAMERA, old))
        assertFalse(gate.consume(ReceiptExternalKind.PICKER, next))
        assertTrue(gate.begin(ReceiptExternalKind.PICKER, next))
        assertTrue(gate.consume(ReceiptExternalKind.PICKER, next))
        assertFalse(gate.consume(ReceiptExternalKind.PICKER, next))
    }

    @Test fun launchFailureReleasesOnlyItsOwnTicketAndNoOwnerResultIsDiscarded() {
        val gate = ReceiptExternalResultGate()
        val old = Any()
        val next = Any()
        assertTrue(gate.begin(ReceiptExternalKind.PERMISSION, old))
        gate.abort(ReceiptExternalKind.CAMERA, old)
        gate.abort(ReceiptExternalKind.PERMISSION, next)
        assertFalse(gate.begin(ReceiptExternalKind.CAMERA, next))
        gate.abort(ReceiptExternalKind.PERMISSION, old)
        assertTrue(gate.begin(ReceiptExternalKind.CAMERA, next))
        assertFalse(gate.consume(ReceiptExternalKind.CAMERA, null))
        assertTrue(gate.begin(ReceiptExternalKind.PERMISSION, old))
        assertTrue(gate.consume(ReceiptExternalKind.PERMISSION, old))
    }
}
