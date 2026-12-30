package com.suzuki.sconnect.data;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java parser for Suzuki authorized service center bills ("Job Card Retail - Tax Invoice")
 * reconstructed from ML Kit OCR lines with bounding boxes.
 */
public final class SuzukiServiceBillParser {

    public static final class OcrLine {
        public final String text;
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public OcrLine(String text, int left, int top, int right, int bottom) {
            this.text = text != null ? text.trim() : "";
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        float centerY() {
            return (top + bottom) / 2.0f;
        }

        int height() {
            return Math.max(1, bottom - top);
        }
    }

    public static final class ParsedItem {
        public String category; // "PART" or "LABOUR"
        public String partNumber = "";
        public String description = "";
        public String hsnSac = "";
        public float taxPercent;
        public float quantity = 1f;
        public float rate;
        public float taxableAmount;
        public float taxAmount;

        public ParsedItem(String category) {
            this.category = category;
        }
    }

    public static final class ParsedBill {
        public String dealerName = "";
        public String dealerGstin = "";
        public String invoiceNumber = "";
        public String jobCardNumber = "";
        public long serviceDateMs;
        public int odometerKm;
        public String serviceType = "";
        public String nextServiceDue = "";
        public String modelName = "";
        public String registrationNumber = "";
        public String serviceAdvisorName = "";
        public float partsSubtotal;
        public float labourSubtotal;
        public float taxTotal;
        public float netTotalAmount;
        public String recommendations = "";
        public String rawText = "";
        public List<ParsedItem> items = new ArrayList<>();

        public int countByCategory(String category) {
            int c = 0;
            for (ParsedItem item : items) {
                if (category.equals(item.category)) {
                    c++;
                }
            }
            return c;
        }
    }

    private static final Pattern GSTIN_LABEL_PATTERN =
            Pattern.compile("Dealer\\s*GSTIN\\s*:?\\s*([0-9A-Z]{15})", Pattern.CASE_INSENSITIVE);
    private static final Pattern GSTIN_GENERIC_PATTERN =
            Pattern.compile("\\b(\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z])\\b");
    private static final Pattern INVOICE_NO_PATTERN =
            Pattern.compile("Invoice\\s*No\\.?\\s*:?\\s*([A-Z0-9][A-Z0-9/\\-]{3,})", Pattern.CASE_INSENSITIVE);
    private static final Pattern JOB_CARD_NO_PATTERN =
            Pattern.compile("Job\\s*Card\\s*No\\.?\\s*:?\\s*([A-Z0-9][A-Z0-9/\\-]{3,})", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_WITH_LABEL_PATTERN =
            Pattern.compile("(?:Job\\s*Card\\s*Date|Invoice\\s*Date|\\bDate)\\s*:?\\s*(\\d{1,2}[/\\-]\\d{1,2}[/\\-]\\d{2,4}(?:\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MILEAGE_PATTERN =
            Pattern.compile("(?:Mileage|Odometer|ODO)\\s*:?\\s*([\\d,]{1,7})(?:\\s*km)?\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MODEL_PATTERN =
            Pattern.compile("\\bModel\\s*:?\\s*([A-Z0-9][A-Z0-9 .\\-/]{1,35}?)(?=\\s{2,}(?:Chassis|Reg|Service|Place|Date|EW|Last)|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern REG_NO_PATTERN =
            Pattern.compile("Reg\\.?\\s*No\\.?\\s*:?\\s*([A-Z]{2}\\s*\\d{1,2}\\s*[A-Z]{0,3}\\s*\\d{1,4})", Pattern.CASE_INSENSITIVE);
    private static final Pattern SERVICE_TYPE_PATTERN =
            Pattern.compile("Service\\s*type\\s*:?\\s*(.+?)(?=\\s{2,}(?:Place|Chassis|EW|Last|Next|Model)|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEXT_SERVICE_PATTERN =
            Pattern.compile("Next\\s*Service\\s*Due\\s*:?\\s*(.+?)(?=\\s{2,}|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SA_NAME_PATTERN =
            Pattern.compile("SA\\s*Name\\s*:?\\s*([A-Z][A-Z .]{1,35}?)(?=\\s{2,}(?:EW|Last|Next|SA\\(|Model|Place)|$)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOR_DEALER_PATTERN =
            Pattern.compile("^For\\s+([A-Z0-9][A-Z0-9 .,&()'\\-]{3,})", Pattern.CASE_INSENSITIVE);
    private static final Pattern DEALER_KEYWORD_PATTERN =
            Pattern.compile("\\b(AUTO|MOTORS|AGENCIES|SUZUKI|PVT\\.?\\s*LTD|LLP|WORKSHOP)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern PART_NUMBER_PATTERN =
            Pattern.compile("\\b(\\d{5}-[A-Z0-9]{5}-[A-Z0-9]{3}|990[A-Z0-9]{2}-[A-Z0-9]{5}-[A-Z0-9]{3}|99000[A-Z0-9]{9,11})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LABOUR_CODE_PATTERN =
            Pattern.compile("^(?:\\d{1,2}\\s+)?([A-Z]{2,5}\\d{2,5})\\s+(.+)$");
    private static final Pattern HSN_SAC_PATTERN = Pattern.compile("\\b(\\d{6,8})\\b");
    private static final Pattern TAX_PCT_PATTERN = Pattern.compile("\\b(\\d{1,2}(?:\\.\\d+)?)\\s*%");
    private static final Pattern DECIMAL_AMOUNT_PATTERN = Pattern.compile("\\b\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,3})?\\b|\\b\\d+(?:\\.\\d{1,3})?\\b");
    private static final Pattern TAX_LINE_PATTERN = Pattern.compile("\\b(?:CGST|SGST|IGST)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern NET_BILL_PATTERN =
            Pattern.compile("(?:Net\\s*Bill\\s*Amount|Grand\\s*Total|Total\\s*Invoice\\s*Amount)[^\\d]*([\\d,]+(?:\\.\\d{1,2})?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUB_TOTAL_PATTERN =
            Pattern.compile("^Sub\\s*Total\\s*Amount\\b(.*)$", Pattern.CASE_INSENSITIVE);

    private SuzukiServiceBillParser() {
    }

    public static ParsedBill parse(List<OcrLine> ocrLines) {
        if (ocrLines == null || ocrLines.isEmpty()) {
            return new ParsedBill();
        }
        List<String> rows = reconstructRows(ocrLines);
        StringBuilder raw = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                raw.append('\n');
            }
            raw.append(rows.get(i));
        }
        return parseRows(rows, raw.toString());
    }

    public static ParsedBill parseText(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return new ParsedBill();
        }
        String[] split = rawText.split("\\r?\\n");
        List<String> rows = new ArrayList<>();
        for (String line : split) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                rows.add(trimmed);
            }
        }
        return parseRows(rows, rawText);
    }

    /**
     * Groups OCR lines into horizontal visual rows using adaptive Y-center tolerance,
     * then sorts segments left-to-right to preserve tabular columns.
     */
    public static List<String> reconstructRows(List<OcrLine> input) {
        List<OcrLine> valid = new ArrayList<>();
        for (OcrLine line : input) {
            if (line != null && !line.text.isEmpty()) {
                valid.add(line);
            }
        }
        if (valid.isEmpty()) {
            return Collections.emptyList();
        }

        int[] heights = new int[valid.size()];
        for (int i = 0; i < valid.size(); i++) {
            heights[i] = valid.get(i).height();
        }
        Arrays.sort(heights);
        int medianHeight = heights[heights.length / 2];
        float yTolerance = Math.max(8f, medianHeight * 0.6f);

        valid.sort(Comparator.comparingDouble(OcrLine::centerY).thenComparingInt(l -> l.left));

        List<List<OcrLine>> clusters = new ArrayList<>();
        List<Float> clusterCenters = new ArrayList<>();

        for (OcrLine line : valid) {
            float cy = line.centerY();
            int bestIdx = -1;
            float bestDiff = Float.MAX_VALUE;
            for (int i = Math.max(0, clusters.size() - 5); i < clusters.size(); i++) {
                float diff = Math.abs(cy - clusterCenters.get(i));
                if (diff <= yTolerance && diff < bestDiff) {
                    bestDiff = diff;
                    bestIdx = i;
                }
            }
            if (bestIdx >= 0) {
                List<OcrLine> row = clusters.get(bestIdx);
                row.add(line);
                float sum = 0f;
                for (OcrLine r : row) {
                    sum += r.centerY();
                }
                clusterCenters.set(bestIdx, sum / row.size());
            } else {
                List<OcrLine> newRow = new ArrayList<>();
                newRow.add(line);
                clusters.add(newRow);
                clusterCenters.add(cy);
            }
        }

        List<String> rows = new ArrayList<>(clusters.size());
        for (List<OcrLine> row : clusters) {
            row.sort(Comparator.comparingInt(l -> l.left));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < row.size(); i++) {
                if (i > 0) {
                    sb.append("  ");
                }
                sb.append(row.get(i).text);
            }
            rows.add(sb.toString().trim());
        }
        return rows;
    }

    private enum Section { HEADER, PARTS, LABOUR, FOOTER }

    private static ParsedBill parseRows(List<String> rows, String rawText) {
        ParsedBill bill = new ParsedBill();
        bill.rawText = rawText != null ? rawText : "";

        Section section = Section.HEADER;
        ParsedItem currentItem = null;
        boolean seenFirstSubtotal = false;
        StringBuilder recommendationsBuf = new StringBuilder();
        boolean inRecommendations = false;
        float gstSum = 0f;

        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i).trim();
            if (row.isEmpty()) {
                continue;
            }
            String lower = row.toLowerCase(Locale.US);

            // Detect section transitions
            if (lower.matches("^parts\\b.*") && section == Section.HEADER) {
                section = Section.PARTS;
                currentItem = null;
                continue;
            }
            if ((lower.matches("^labour\\b.*") || lower.matches("^labor\\b.*"))
                    && !lower.contains("labour charges")
                    && (section == Section.PARTS || section == Section.HEADER)) {
                section = Section.LABOUR;
                currentItem = null;
                continue;
            }
            if (lower.startsWith("recommendations") || lower.startsWith("sub total")
                    || lower.startsWith("net bill amount") || lower.startsWith("grand total")) {
                section = Section.FOOTER;
                currentItem = null;
            }

            // Always scan header/footer metadata fields when not yet found
            if (section == Section.HEADER || section == Section.FOOTER) {
                extractMetadata(row, bill);
            }

            if (section == Section.PARTS) {
                if (lower.startsWith("demanded repairs") || lower.startsWith("srl.")
                        || lower.contains("part number") || lower.contains("hsn/sac")) {
                    continue;
                }
                Matcher partMatcher = PART_NUMBER_PATTERN.matcher(row);
                if (partMatcher.find()) {
                    ParsedItem item = parsePartRow(row, partMatcher);
                    if (item != null) {
                        bill.items.add(item);
                        currentItem = item;
                    }
                } else if (currentItem != null && isContinuationText(row)) {
                    currentItem.description = (currentItem.description + " " + row).trim();
                }
                continue;
            }

            if (section == Section.LABOUR) {
                if (lower.startsWith("demanded repairs") || lower.startsWith("srl.")) {
                    continue;
                }
                Matcher labourMatcher = LABOUR_CODE_PATTERN.matcher(row);
                if (labourMatcher.matches()) {
                    ParsedItem item = parseLabourRow(labourMatcher.group(1), labourMatcher.group(2));
                    bill.items.add(item);
                    currentItem = item;
                } else if (currentItem != null) {
                    if (lower.startsWith("for ") || lower.startsWith("dealer gstin")) {
                        section = Section.FOOTER;
                        currentItem = null;
                        extractMetadata(row, bill);
                        continue;
                    }
                    // Append wrapped description, pulling trailing amount if it landed on the wrapped line
                    if (currentItem.taxableAmount == 0f) {
                        float trailing = extractTrailingAmount(row);
                        if (trailing > 0f) {
                            currentItem.taxableAmount = trailing;
                            currentItem.rate = trailing;
                        }
                    }
                    String cleaned = stripTrailingNumbers(row);
                    if (!cleaned.isEmpty() && isContinuationText(cleaned)) {
                        currentItem.description = (currentItem.description + " " + cleaned).trim();
                    }
                }
                continue;
            }

            if (section == Section.FOOTER) {
                if (lower.startsWith("recommendations")) {
                    inRecommendations = true;
                    String afterColon = row.replaceFirst("(?i)^recommendations\\s*:?\\s*", "").trim();
                    if (!afterColon.isEmpty() && !lower.contains("sub total")) {
                        recommendationsBuf.append(afterColon);
                    }
                    continue;
                }
                if (inRecommendations) {
                    if (lower.startsWith("for ") || lower.startsWith("authorised")
                            || lower.startsWith("authorized") || lower.startsWith("dealer gstin")
                            || lower.startsWith("sub total") || lower.startsWith("net bill")
                            || TAX_LINE_PATTERN.matcher(row).find()) {
                        inRecommendations = false;
                    } else if (recommendationsBuf.length() < 300) {
                        if (recommendationsBuf.length() > 0) {
                            recommendationsBuf.append(' ');
                        }
                        recommendationsBuf.append(row);
                    }
                }

                Matcher subMatcher = SUB_TOTAL_PATTERN.matcher(row);
                if (subMatcher.matches()) {
                    List<Float> nums = extractAmounts(subMatcher.group(1));
                    if (!seenFirstSubtotal && !nums.isEmpty()) {
                        seenFirstSubtotal = true;
                        bill.partsSubtotal = nums.get(0);
                        if (nums.size() >= 3) {
                            bill.labourSubtotal = nums.get(nums.size() - 1);
                        } else if (nums.size() == 2 && nums.get(1) > 0f) {
                            bill.labourSubtotal = nums.get(1);
                        }
                    }
                    continue;
                }

                if (TAX_LINE_PATTERN.matcher(row).find()) {
                    String afterPct = row;
                    int pctIdx = row.indexOf('%');
                    if (pctIdx >= 0 && pctIdx + 1 < row.length()) {
                        afterPct = row.substring(pctIdx + 1);
                    }
                    for (Float amt : extractAmounts(afterPct)) {
                        gstSum += amt;
                    }
                    continue;
                }

                Matcher netMatcher = NET_BILL_PATTERN.matcher(row);
                if (netMatcher.find()) {
                    bill.netTotalAmount = parseFloatSafe(netMatcher.group(1));
                }
            }
        }

        bill.recommendations = recommendationsBuf.toString().trim();
        if (gstSum > 0f) {
            bill.taxTotal = round2(gstSum);
        }

        // Compute fallbacks from line items if summary lines were missed by OCR
        float itemPartsSum = 0f;
        float itemLabourSum = 0f;
        float itemTaxSum = 0f;
        for (ParsedItem item : bill.items) {
            if (item.taxAmount == 0f && item.taxPercent > 0f && item.taxableAmount > 0f) {
                item.taxAmount = round2(item.taxableAmount * (item.taxPercent / 100f));
            }
            itemTaxSum += item.taxAmount;
            if ("LABOUR".equals(item.category)) {
                itemLabourSum += item.taxableAmount;
            } else {
                itemPartsSum += item.taxableAmount;
            }
        }
        if (bill.partsSubtotal == 0f && itemPartsSum > 0f) {
            bill.partsSubtotal = round2(itemPartsSum);
        }
        if (bill.labourSubtotal == 0f && itemLabourSum > 0f) {
            bill.labourSubtotal = round2(itemLabourSum);
        }
        if (bill.taxTotal == 0f && itemTaxSum > 0f) {
            bill.taxTotal = round2(itemTaxSum);
        }
        if (bill.netTotalAmount == 0f && (bill.partsSubtotal > 0f || bill.labourSubtotal > 0f)) {
            bill.netTotalAmount = Math.round(bill.partsSubtotal + bill.labourSubtotal + bill.taxTotal);
        }

        return bill;
    }

    private static void extractMetadata(String row, ParsedBill bill) {
        String lower = row.toLowerCase(Locale.US);

        if (bill.dealerGstin.isEmpty()) {
            Matcher m = GSTIN_LABEL_PATTERN.matcher(row);
            if (m.find()) {
                bill.dealerGstin = m.group(1).toUpperCase(Locale.US);
            } else {
                Matcher gm = GSTIN_GENERIC_PATTERN.matcher(row);
                if (gm.find()) {
                    bill.dealerGstin = gm.group(1).toUpperCase(Locale.US);
                }
            }
        }

        Matcher forMatcher = FOR_DEALER_PATTERN.matcher(row);
        if (forMatcher.find()) {
            String candidate = forMatcher.group(1)
                    .replaceAll("(?i)\\s+(?:net\\s+bill\\s+amount|grand\\s+total|sub\\s+total|authorised\\s+signatory|authorized\\s+signatory|dealer\\s+gstin).*$", "")
                    .trim();
            if (candidate.length() >= 4) {
                bill.dealerName = candidate;
            }
        } else if (bill.dealerName.isEmpty()
                && !lower.startsWith("no.")
                && !lower.startsWith("pin")
                && !lower.contains("gstin")
                && !lower.contains("invoice")
                && !lower.contains("customer")
                && DEALER_KEYWORD_PATTERN.matcher(row).find()
                && row.length() <= 60) {
            bill.dealerName = row.trim();
        }

        if (bill.invoiceNumber.isEmpty()) {
            Matcher m = INVOICE_NO_PATTERN.matcher(row);
            if (m.find()) {
                bill.invoiceNumber = m.group(1).trim();
            }
        }
        if (bill.jobCardNumber.isEmpty()) {
            Matcher m = JOB_CARD_NO_PATTERN.matcher(row);
            if (m.find()) {
                bill.jobCardNumber = m.group(1).trim();
            }
        }
        if (bill.serviceDateMs == 0L && !lower.contains("last periodic")) {
            Matcher m = DATE_WITH_LABEL_PATTERN.matcher(row);
            if (m.find()) {
                long parsed = parseDateToMs(m.group(1));
                if (parsed > 0L) {
                    bill.serviceDateMs = parsed;
                }
            }
        }
        if (bill.odometerKm == 0) {
            Matcher m = MILEAGE_PATTERN.matcher(row);
            if (m.find()) {
                try {
                    int val = Integer.parseInt(m.group(1).replace(",", ""));
                    if (val > 0 && val < 1_000_000) {
                        bill.odometerKm = val;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (bill.modelName.isEmpty()) {
            Matcher m = MODEL_PATTERN.matcher(row);
            if (m.find()) {
                bill.modelName = m.group(1).trim();
            }
        }
        if (bill.registrationNumber.isEmpty()) {
            Matcher m = REG_NO_PATTERN.matcher(row);
            if (m.find()) {
                bill.registrationNumber = m.group(1).replaceAll("\\s+", "").toUpperCase(Locale.US);
            }
        }
        if (bill.serviceType.isEmpty()) {
            Matcher m = SERVICE_TYPE_PATTERN.matcher(row);
            if (m.find()) {
                bill.serviceType = m.group(1).trim();
            }
        }
        if (bill.nextServiceDue.isEmpty()) {
            Matcher m = NEXT_SERVICE_PATTERN.matcher(row);
            if (m.find()) {
                bill.nextServiceDue = m.group(1).trim();
            }
        }
        if (bill.serviceAdvisorName.isEmpty()) {
            Matcher m = SA_NAME_PATTERN.matcher(row);
            if (m.find()) {
                bill.serviceAdvisorName = m.group(1).trim();
            }
        }
    }

    private static ParsedItem parsePartRow(String row, Matcher partMatcher) {
        ParsedItem item = new ParsedItem("PART");
        item.partNumber = partMatcher.group(1).toUpperCase(Locale.US);

        String rest = row.substring(partMatcher.end()).trim();
        if (rest.isEmpty()) {
            return null;
        }

        // Find tax percentage (anchors the right-side numeric columns cleanly)
        Matcher taxMatcher = TAX_PCT_PATTERN.matcher(rest);
        if (taxMatcher.find()) {
            item.taxPercent = parseFloatSafe(taxMatcher.group(1));
            String leftPart = rest.substring(0, taxMatcher.start()).trim();
            String rightPart = rest.substring(taxMatcher.end()).trim();

            Matcher hsnMatcher = HSN_SAC_PATTERN.matcher(leftPart);
            int lastHsnStart = -1;
            String lastHsn = "";
            while (hsnMatcher.find()) {
                lastHsnStart = hsnMatcher.start();
                lastHsn = hsnMatcher.group(1);
            }
            if (lastHsnStart >= 0) {
                item.hsnSac = lastHsn;
                item.description = leftPart.substring(0, lastHsnStart).trim();
            } else {
                item.description = leftPart;
            }

            // Columns after Tax%: Qty, Rate, Taxable Amount, Tax Paid Amount
            List<Float> nums = extractAmounts(rightPart);
            if (nums.size() >= 3) {
                item.quantity = nums.get(0);
                item.rate = nums.get(1);
                item.taxableAmount = nums.get(2);
                if (nums.size() >= 4) {
                    float explicitTax = nums.get(3);
                    item.taxAmount = explicitTax > 0f ? explicitTax
                            : round2(item.taxableAmount * (item.taxPercent / 100f));
                }
            } else if (nums.size() == 2) {
                item.rate = nums.get(0);
                item.taxableAmount = nums.get(1);
            } else if (nums.size() == 1) {
                item.taxableAmount = nums.get(0);
                item.rate = nums.get(0);
            }
        } else {
            // Fallback when OCR misses the '%' column
            Matcher hsnMatcher = HSN_SAC_PATTERN.matcher(rest);
            if (hsnMatcher.find()) {
                item.hsnSac = hsnMatcher.group(1);
                item.description = rest.substring(0, hsnMatcher.start()).trim();
                List<Float> nums = extractAmounts(rest.substring(hsnMatcher.end()));
                if (nums.size() >= 3) {
                    item.quantity = nums.get(0);
                    item.rate = nums.get(1);
                    item.taxableAmount = nums.get(2);
                } else if (!nums.isEmpty()) {
                    item.taxableAmount = nums.get(nums.size() - 1);
                }
            } else {
                item.description = stripTrailingNumbers(rest);
                item.taxableAmount = extractTrailingAmount(rest);
            }
        }

        item.description = item.description.replaceAll("\\s{2,}", " ").trim();
        return item;
    }

    private static ParsedItem parseLabourRow(String code, String rest) {
        ParsedItem item = new ParsedItem("LABOUR");
        item.partNumber = code.toUpperCase(Locale.US);
        item.quantity = 1f;

        Matcher hsnMatcher = HSN_SAC_PATTERN.matcher(rest);
        if (hsnMatcher.find()) {
            item.hsnSac = hsnMatcher.group(1);
            item.description = rest.substring(0, hsnMatcher.start()).trim();
            List<Float> nums = extractAmounts(rest.substring(hsnMatcher.end()));
            if (!nums.isEmpty()) {
                item.taxableAmount = nums.get(nums.size() - 1);
                item.rate = item.taxableAmount;
            }
        } else {
            item.taxableAmount = extractTrailingAmount(rest);
            item.rate = item.taxableAmount;
            item.description = stripTrailingNumbers(rest);
        }
        item.description = item.description.replaceAll("\\s{2,}", " ").trim();
        return item;
    }

    private static boolean isContinuationText(String row) {
        if (row == null || row.isEmpty() || row.length() > 60) {
            return false;
        }
        String lower = row.toLowerCase(Locale.US);
        if (lower.startsWith("sub total") || lower.startsWith("cgst") || lower.startsWith("sgst")
                || lower.startsWith("igst") || lower.startsWith("net bill")
                || lower.startsWith("for ") || lower.startsWith("recommendations")
                || lower.contains("authorised signatory") || lower.contains("dealer gstin")) {
            return false;
        }
        return row.matches(".*[A-Za-z].*");
    }

    private static List<Float> extractAmounts(String text) {
        List<Float> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        Matcher m = DECIMAL_AMOUNT_PATTERN.matcher(text);
        while (m.find()) {
            out.add(parseFloatSafe(m.group()));
        }
        return out;
    }

    private static float extractTrailingAmount(String text) {
        List<Float> amounts = extractAmounts(text);
        return amounts.isEmpty() ? 0f : amounts.get(amounts.size() - 1);
    }

    private static String stripTrailingNumbers(String text) {
        return text == null ? "" : text.replaceAll("(?:\\s+[\\d,]+(?:\\.\\d+)?)+\\s*$", "").trim();
    }

    private static float parseFloatSafe(String raw) {
        if (raw == null) {
            return 0f;
        }
        try {
            return Float.parseFloat(raw.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    private static float round2(float value) {
        return Math.round(value * 100f) / 100f;
    }

    public static long parseDateToMs(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0L;
        }
        String cleaned = raw.trim().replaceAll("\\s+", " ");
        String[] formats = {
                "dd/MM/yyyy HH:mm:ss",
                "dd/MM/yyyy HH:mm",
                "dd/MM/yyyy",
                "dd-MM-yyyy HH:mm:ss",
                "dd-MM-yyyy HH:mm",
                "dd-MM-yyyy",
                "dd-MM-yy",
                "dd/MM/yy"
        };
        for (String pattern : formats) {
            SimpleDateFormat sdf = new SimpleDateFormat(pattern, Locale.US);
            sdf.setLenient(false);
            try {
                Date d = sdf.parse(cleaned);
                if (d != null) {
                    return d.getTime();
                }
            } catch (ParseException ignored) {
            }
        }
        return 0L;
    }
}
