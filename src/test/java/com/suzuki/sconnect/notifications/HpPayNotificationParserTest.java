package com.suzuki.sconnect.notifications;

import org.junit.Test;

import static org.junit.Assert.*;

public class HpPayNotificationParserTest {

    private static final long TS = 1796720000000L;

    @Test
    public void parse_hpPayAppPushWithLitres() {
        HpPayNotificationParser.ParseResult res = HpPayNotificationParser.parse(
                "com.hpcl.hppay",
                "Fueling Successful",
                "Thank you for fueling 2.50 Ltrs of Petrol worth Rs.250.00 at HPCL Station. Txn ID: HP9876543",
                TS);

        assertNotNull(res);
        assertEquals(HpPayNotificationParser.Type.LITRES, res.type);
        assertEquals(2.50f, res.litres, 0.001f);
        assertEquals(250.0f, res.amountRs, 0.01f);
        assertEquals("TXN:HP9876543", res.dedupKey);
    }

    @Test
    public void parse_smsWithExplicitQtyLitres() {
        HpPayNotificationParser.ParseResult res = HpPayNotificationParser.parse(
                "com.google.android.apps.messaging",
                "AD-HPPAY",
                "HPCL: Paid Rs 200.00 for Qty: 1.94 L MS Petrol via HP PAY Ref No 11223344",
                TS);

        assertNotNull(res);
        assertEquals(HpPayNotificationParser.Type.LITRES, res.type);
        assertEquals(1.94f, res.litres, 0.001f);
        assertEquals("TXN:11223344", res.dedupKey);
    }

    @Test
    public void parse_amountOnlySmsReturnsPaymentOnly() {
        HpPayNotificationParser.ParseResult res = HpPayNotificationParser.parse(
                "com.google.android.apps.messaging",
                "VM-HPPAY",
                "Dear Customer, Rs. 300.00 paid at HPCL Fuel Station via HP Pay. RRN 4455667788",
                TS);

        assertNotNull(res);
        assertEquals(HpPayNotificationParser.Type.PAYMENT_ONLY, res.type);
        assertEquals(0f, res.litres, 0.001f);
        assertEquals(300.0f, res.amountRs, 0.01f);
        assertEquals("TXN:4455667788", res.dedupKey);
    }

    @Test
    public void parse_rejectsOtpWalletLoadAndNonHpMessages() {
        assertNull(HpPayNotificationParser.parse(
                "com.google.android.apps.messaging",
                "HP Pay",
                "123456 is your OTP for HP Pay login.",
                TS));

        assertNull(HpPayNotificationParser.parse(
                "com.hpcl.hppay",
                "HP Pay Wallet",
                "Rs. 500.00 added to wallet successfully.",
                TS));

        assertNull(HpPayNotificationParser.parse(
                "com.google.android.apps.messaging",
                "IOCL",
                "Paid Rs. 200 for 2.00 L Petrol at IndianOil",
                TS));
    }

    @Test
    public void parse_rejectsOutOfRangeLitres() {
        assertNull(HpPayNotificationParser.parse(
                "com.hpcl.hppay",
                "HP Pay",
                "Fueling of 0.05 L completed",
                TS));

        assertNull(HpPayNotificationParser.parse(
                "com.hpcl.hppay",
                "HP Pay",
                "Fueling of 120.0 L completed",
                TS));
    }
}
