package com.suzuki.sconnect.data;

import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

import static org.junit.Assert.*;

public class SuzukiServiceBillParserTest {

    private static final String SAMPLE_SUZUKI_BILL = String.join("\n",
            "ARYAN AUTO AGENCIES PVT. LTD.",
            "NO.178, KHATA NO.410, SY.NO.4/2A,",
            "HOODI VILLAGE, MAHADEVPURA POST,",
            "BANGALORE, KARNATAKA,",
            "Pin:560048",
            "Job Card Retail - Tax Invoice",
            "Customer Name & Address : ID : 2563014357  Invoice No. : 5/BC/26002343",
            "Date : 23/12/2026 11:08:56",
            "Job Card No. : JC26002265",
            "Job Card Date: 23/12/2026",
            "Model : GIXXER SF 250 RC",
            "Chassis No. : MB8ED223FS8100234",
            "Service type : 5th Paid Service",
            "Place of Supply: KARNATAKA",
            "Reg.No. : KA01KM5977  Mileage :5801",
            "SA Name : RAKESH S  EW Type : NA",
            "SA(M) : 9731141236  Last Periodic Service : 4730 (10-06-26)",
            "Next Service Due : 6th Paid Service",
            "Srl. Part Number Description HSN/SAC Tax Qty. Rate Taxable Amount Tax Paid Amount Labour Charges",
            "Parts",
            "Demanded Repairs-Others/Suggested Jobs",
            "1 01550-0616A-000 BOLT 87141090 18% 2.000 7.62 15.24 0.00",
            "2 08313-2006B-000 NUT,FRONT LICENSE PLATE 73181600 18% 1.000 7.62 7.62 0.00",
            "3 08316-1006B-000 NUT 73181600 18% 1.000 3.38 3.38 0.00",
            "4 09168-12L02-000 GASKET 40169340 18% 1.000 6.77 6.77 0.00",
            "5 09280-54001-000 O-RING,OIL FILTER CAP 40169320 18% 1.000 17.79 17.79 0.00",
            "6 16510-33G10-000 FILTER, ENG OIL 84212300 18% 1.000 61.01 61.01 0.00",
            "7 99000F10771C000 WASTE CLOTH 52029900 5% 8.000 4.76 38.08 0.00",
            "8 99000F10772C000 EMERY SHEET 68052010 18% 4.000 11.86 47.44 0.00",
            "9 99000F10773C000 GREASE 34039900 18% 4.000 11.86 47.44 0.00",
            "10 99000F10775C000 RUST SPRAY 34059090 18% 1.000 46.61 46.61 0.00",
            "11 990P0-21010-001 ECSTAR FULL SYN ENG. OIL 10W-40 27101980 18% 1.400 751.69 1052.37 0.00",
            "R90",
            "12 990P0-36020-P03 ECSTAR ENGINE CARBON CLEANER 34029099 18% 1.000 127.11 127.11 0.00",
            "13 990P0-59010-P40 ECSTAR CHAIN CLEAN 400ML 34031900 18% 0.200 462.71 92.54 0.00",
            "14 990P0-59020-P40 ECSTAR CHAIN LUBE 400ML 34031900 18% 0.175 500.84 87.65 0.00",
            "Labour",
            "Demanded Repairs-Others/Suggested Jobs",
            "1 ZPS001 General service (Shampoo wash or Dry 998729 575.00",
            "wash, Periodic Service)",
            "Recommendations :",
            "Sub Total Amount : 1,651.05 0.00 575.00",
            "CGST @ 9% : 145.16 51.75",
            "SGST @ 9% : 145.16 51.75",
            "CGST @ 2.5% : 0.95",
            "SGST @ 2.5% : 0.95",
            "Sub Total Amount : 1,943.27 0.00 678.50",
            "For ARYAN AUTO AGENCIES PVT. LTD. Net Bill Amount (Rounded) : 2,622.00",
            "Authorised Signatory",
            "Dealer GSTIN : 29AAFCA2076E1ZT"
    );

    @Test
    public void parseText_extractsCompleteSuzukiInvoice() {
        SuzukiServiceBillParser.ParsedBill bill = SuzukiServiceBillParser.parseText(SAMPLE_SUZUKI_BILL);

        assertEquals("ARYAN AUTO AGENCIES PVT. LTD.", bill.dealerName);
        assertEquals("29AAFCA2076E1ZT", bill.dealerGstin);
        assertEquals("5/BC/26002343", bill.invoiceNumber);
        assertEquals("JC26002265", bill.jobCardNumber);
        assertEquals(5801, bill.odometerKm);
        assertEquals("GIXXER SF 250 RC", bill.modelName);
        assertEquals("KA01KM5977", bill.registrationNumber);
        assertEquals("5th Paid Service", bill.serviceType);
        assertEquals("6th Paid Service", bill.nextServiceDue);
        assertEquals("RAKESH S", bill.serviceAdvisorName);

        assertTrue(bill.serviceDateMs > 0L);
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(bill.serviceDateMs);
        assertEquals(2026, cal.get(Calendar.YEAR));
        assertEquals(Calendar.DECEMBER, cal.get(Calendar.MONTH));
        assertEquals(23, cal.get(Calendar.DAY_OF_MONTH));

        assertEquals(14, bill.countByCategory("PART"));
        assertEquals(1, bill.countByCategory("LABOUR"));

        SuzukiServiceBillParser.ParsedItem oil = bill.items.get(10);
        assertEquals("990P0-21010-001", oil.partNumber);
        assertTrue(oil.description.contains("ECSTAR FULL SYN ENG. OIL 10W-40"));
        assertTrue(oil.description.contains("R90"));
        assertEquals("27101980", oil.hsnSac);
        assertEquals(18f, oil.taxPercent, 0.01f);
        assertEquals(1.4f, oil.quantity, 0.001f);
        assertEquals(751.69f, oil.rate, 0.01f);
        assertEquals(1052.37f, oil.taxableAmount, 0.01f);

        SuzukiServiceBillParser.ParsedItem wasteCloth = bill.items.get(6);
        assertEquals("99000F10771C000", wasteCloth.partNumber);
        assertEquals(5f, wasteCloth.taxPercent, 0.01f);
        assertEquals(8.0f, wasteCloth.quantity, 0.001f);
        assertEquals(38.08f, wasteCloth.taxableAmount, 0.01f);

        SuzukiServiceBillParser.ParsedItem labour = bill.items.get(14);
        assertEquals("LABOUR", labour.category);
        assertEquals("ZPS001", labour.partNumber);
        assertEquals("998729", labour.hsnSac);
        assertEquals(575.00f, labour.taxableAmount, 0.01f);
        assertTrue(labour.description.contains("Periodic Service"));

        assertEquals(1651.05f, bill.partsSubtotal, 0.01f);
        assertEquals(575.00f, bill.labourSubtotal, 0.01f);
        assertEquals(395.72f, bill.taxTotal, 0.01f);
        assertEquals(2622.00f, bill.netTotalAmount, 0.01f);
    }

    @Test
    public void parse_reconstructsRowsFromSkewedOcrBoundingBoxes() {
        List<SuzukiServiceBillParser.OcrLine> lines = Arrays.asList(
                new SuzukiServiceBillParser.OcrLine("Mileage :5801", 320, 124, 500, 144),
                new SuzukiServiceBillParser.OcrLine("Reg.No. : KA01KM5977", 40, 120, 260, 140),
                new SuzukiServiceBillParser.OcrLine("Parts", 40, 200, 100, 220),
                new SuzukiServiceBillParser.OcrLine("16510-33G10-000", 80, 240, 220, 260),
                new SuzukiServiceBillParser.OcrLine("61.01", 680, 245, 740, 265),
                new SuzukiServiceBillParser.OcrLine("FILTER, ENG OIL", 240, 242, 420, 262),
                new SuzukiServiceBillParser.OcrLine("84212300 18% 1.000 61.01", 430, 244, 670, 264),
                new SuzukiServiceBillParser.OcrLine("Net Bill Amount (Rounded) :", 400, 320, 620, 340),
                new SuzukiServiceBillParser.OcrLine("72.00", 650, 322, 740, 342)
        );

        SuzukiServiceBillParser.ParsedBill bill = SuzukiServiceBillParser.parse(lines);
        assertEquals("KA01KM5977", bill.registrationNumber);
        assertEquals(5801, bill.odometerKm);
        assertEquals(1, bill.countByCategory("PART"));
        assertEquals("16510-33G10-000", bill.items.get(0).partNumber);
        assertEquals("FILTER, ENG OIL", bill.items.get(0).description);
        assertEquals(61.01f, bill.items.get(0).taxableAmount, 0.01f);
        assertEquals(72.00f, bill.netTotalAmount, 0.01f);
    }

    @Test
    public void parseText_fallsBackToLineItemTotalsWhenSummaryMissing() {
        String partial = String.join("\n",
                "Parts",
                "1 16510-33G10-000 FILTER, ENG OIL 84212300 18% 1.000 100.00 100.00 0.00",
                "Labour",
                "1 ZPS001 Periodic Service 998729 500.00"
        );
        SuzukiServiceBillParser.ParsedBill bill = SuzukiServiceBillParser.parseText(partial);
        assertEquals(100.00f, bill.partsSubtotal, 0.01f);
        assertEquals(500.00f, bill.labourSubtotal, 0.01f);
        assertEquals(18.00f, bill.taxTotal, 0.01f);
        assertEquals(618.00f, bill.netTotalAmount, 0.01f);
    }
}
