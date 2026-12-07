package com.spizganed.quickbuds.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import com.spizganed.quickbuds.ui.BudLabRoutePolicy.Verdict

class BudLabRoutePolicyTest {
    @Test fun unknownRoute() = assertEquals(Verdict.UNKNOWN, BudLabRoutePolicy.classify(false, false, null, null))
    @Test fun speakerIsNotBluetooth() = assertEquals(Verdict.NON_BLUETOOTH, BudLabRoutePolicy.classify(true, false, "AB", "AB"))
    @Test fun selectedAddressMatchesIgnoringCase() = assertEquals(Verdict.MATCH, BudLabRoutePolicy.classify(true, true, "AA:BB", "aa:bb"))
    @Test fun missingAddressCannotVerify() = assertEquals(Verdict.OTHER_BLUETOOTH, BudLabRoutePolicy.classify(true, true, null, "AA"))
    @Test fun otherBluetoothIsNotSelected() = assertEquals(Verdict.OTHER_BLUETOOTH, BudLabRoutePolicy.classify(true, true, "AA", "BB"))
    @Test fun blankAddressesCannotVerify() = assertEquals(Verdict.OTHER_BLUETOOTH, BudLabRoutePolicy.classify(true, true, "", ""))
}
