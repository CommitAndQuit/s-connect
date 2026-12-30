package com.suzuki.sconnect.notifications;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RemoteViews;
import android.widget.TextView;

import com.suzuki.sconnect.ble.protocol.SuzukiPacketBuilder;
import com.suzuki.sconnect.utils.DebugLogger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Google Maps active turn-by-turn navigation notifications into cluster-ready turn data.
 */
public final class GoogleMapsNotificationParser {

    public static final String GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps";
    private static final String PROGRESS_STYLE_TEMPLATE = "android.app.Notification$ProgressStyle";
    private static final String EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText";

    private static final Pattern DISTANCE_PATTERN =
            Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(km|m)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBTEXT_REMAINING_PATTERN =
            Pattern.compile("\\((\\d+(?:[.,]\\d+)?)\\s*(km|m)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ETA_PATTERN =
            Pattern.compile("(\\d{1,2}):(\\d{2})(?:\\s*(AM|PM))?", Pattern.CASE_INSENSITIVE);

    private GoogleMapsNotificationParser() {
    }

    public static final class NavTurnData {
        public final int distanceMeters;
        public final int remainingRouteMeters;
        public final int turnIconId;
        public final String instruction;
        public final String etaFormatted;
        public final boolean isStarting;
        public final boolean isRerouting;

        public NavTurnData(int distanceMeters, int remainingRouteMeters, int turnIconId,
                String instruction, String etaFormatted, boolean isStarting, boolean isRerouting) {
            this.distanceMeters = distanceMeters;
            this.remainingRouteMeters = remainingRouteMeters;
            this.turnIconId = turnIconId;
            this.instruction = instruction;
            this.etaFormatted = etaFormatted;
            this.isStarting = isStarting;
            this.isRerouting = isRerouting;
        }
    }

    public static boolean isGoogleMapsNavigationNotification(StatusBarNotification sbn) {
        if (sbn == null || !GOOGLE_MAPS_PACKAGE.equals(sbn.getPackageName())) {
            return false;
        }
        Notification n = sbn.getNotification();
        if (n == null) {
            return false;
        }
        return Notification.CATEGORY_NAVIGATION.equals(n.category) || sbn.isOngoing();
    }

    public static NavTurnData parse(Context context, StatusBarNotification sbn) {
        if (!isGoogleMapsNavigationNotification(sbn)) {
            return null;
        }
        Notification n = sbn.getNotification();
        Bundle extras = n.extras != null ? n.extras : Bundle.EMPTY;

        String title = charSeqToString(extras.getCharSequence(Notification.EXTRA_TITLE));
        String shortCritical = charSeqToString(extras.getCharSequence(EXTRA_SHORT_CRITICAL_TEXT));
        String subText = charSeqToString(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
        String extraText = charSeqToString(extras.getCharSequence(Notification.EXTRA_TEXT));
        String template = charSeqToString(extras.getCharSequence(Notification.EXTRA_TEMPLATE));
        int progress = extras.getInt(Notification.EXTRA_PROGRESS, 0);
        int progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0);

        List<String> rvTexts = Collections.emptyList();
        if (title.trim().isEmpty() || (subText.trim().isEmpty() && !PROGRESS_STYLE_TEMPLATE.equals(template))) {
            rvTexts = extractRemoteViewTexts(context, n);
        }

        NavTurnData parsed = parseFields(
                title, shortCritical, subText, extraText, template, progress, progressMax, rvTexts);
        if (parsed == null && Notification.CATEGORY_NAVIGATION.equals(n.category)) {
            DebugLogger.w("GMapsParser", String.format(Locale.US,
                    "Unable to parse CATEGORY_NAVIGATION notif (template=%s, titleLen=%d, extraTextLen=%d, subTextLen=%d, chipLen=%d, rvTexts=%d)",
                    template, title.length(), extraText.length(), subText.length(), shortCritical.length(), rvTexts.size()));
        }
        return parsed;
    }

    public static NavTurnData parseFields(
            String rawTitle,
            String rawShortCriticalText,
            String rawSubText,
            String rawExtraText,
            String template,
            int progress,
            int progressMax,
            List<String> fallbackTexts) {

        String title = normalizeSpaces(rawTitle);
        String extraText = normalizeSpaces(rawExtraText);
        if (title.isEmpty() && !extraText.isEmpty()) {
            title = extraText;
        }
        if (title.isEmpty() && fallbackTexts != null && !fallbackTexts.isEmpty()) {
            title = normalizeSpaces(fallbackTexts.get(0));
        }
        if (title.isEmpty()) {
            return null;
        }

        String lowerTitle = title.toLowerCase(Locale.US);
        if (lowerTitle.startsWith("starting navigation")) {
            return new NavTurnData(0, 0, SuzukiPacketBuilder.TurnIcon.NONE, title, "1200PM", true, false);
        }
        if (lowerTitle.contains("rerouting")) {
            return new NavTurnData(0, 0, SuzukiPacketBuilder.TurnIcon.NONE, title, "1200PM", false, true);
        }

        String distanceChip = normalizeSpaces(rawShortCriticalText);
        String instruction = title;
        String titleDistPart = "";

        int sep = title.indexOf(" · ");
        if (sep > 0) {
            titleDistPart = title.substring(0, sep).trim();
            instruction = title.substring(sep + 3).trim();
        } else {
            int bulletSep = title.indexOf(" • ");
            if (bulletSep > 0) {
                String candidateDist = title.substring(0, bulletSep).trim();
                if (parseDistanceMeters(candidateDist) >= 0) {
                    titleDistPart = candidateDist;
                    instruction = title.substring(bulletSep + 3).trim();
                }
            }
        }
        if (instruction.isEmpty()) {
            instruction = title;
        }

        int parsedDist = parseDistanceMeters(distanceChip.isEmpty() ? titleDistPart : distanceChip);
        if (parsedDist < 0 && !distanceChip.isEmpty() && !titleDistPart.isEmpty()) {
            parsedDist = parseDistanceMeters(titleDistPart);
        }
        int distanceMeters = Math.max(0, parsedDist);

        String subText = normalizeSpaces(rawSubText);
        int remainingMeters = resolveRemainingRouteMeters(
                template, progress, progressMax, subText, fallbackTexts, distanceMeters);

        String etaSource = !subText.isEmpty() ? subText : joinFallbackTexts(fallbackTexts, 1);
        String etaFormatted = parseEtaToClusterFormat(etaSource);
        int turnIconId = mapInstructionToTurnIcon(instruction);

        return new NavTurnData(distanceMeters, remainingMeters, turnIconId, instruction, etaFormatted, false, false);
    }

    private static int resolveRemainingRouteMeters(
            String template,
            int progress,
            int progressMax,
            String subText,
            List<String> fallbackTexts,
            int fallbackDistanceMeters) {

        if (PROGRESS_STYLE_TEMPLATE.equals(template) && progressMax > 0) {
            return Math.max(0, progressMax - Math.max(0, progress));
        }

        int subDist = parseSubTextRemainingMeters(subText);
        if (subDist >= 0) {
            return subDist;
        }

        if (fallbackTexts != null) {
            for (int i = 1; i < fallbackTexts.size(); i++) {
                String candidate = normalizeSpaces(fallbackTexts.get(i));
                int d = parseSubTextRemainingMeters(candidate);
                if (d >= 0) {
                    return d;
                }
                d = parseDistanceMeters(candidate);
                if (d >= 0) {
                    return d;
                }
            }
        }

        return Math.max(0, fallbackDistanceMeters);
    }

    public static int parseDistanceMeters(String raw) {
        if (raw == null || raw.isEmpty()) {
            return -1;
        }
        Matcher m = DISTANCE_PATTERN.matcher(normalizeSpaces(raw));
        if (!m.find()) {
            return -1;
        }
        return toMeters(m.group(1), m.group(2));
    }

    private static int parseSubTextRemainingMeters(String subText) {
        if (subText == null || subText.isEmpty()) {
            return -1;
        }
        Matcher parenMatcher = SUBTEXT_REMAINING_PATTERN.matcher(subText);
        if (parenMatcher.find()) {
            return toMeters(parenMatcher.group(1), parenMatcher.group(2));
        }
        return parseDistanceMeters(subText);
    }

    private static int toMeters(String numberText, String unitText) {
        try {
            double value = Double.parseDouble(numberText.replace(',', '.'));
            if ("km".equalsIgnoreCase(unitText)) {
                return (int) Math.round(value * 1000.0);
            }
            return (int) Math.round(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static String parseEtaToClusterFormat(String rawSubText) {
        if (rawSubText == null || rawSubText.isEmpty()) {
            return "1200PM";
        }
        Matcher m = ETA_PATTERN.matcher(normalizeSpaces(rawSubText));
        if (!m.find()) {
            return "1200PM";
        }
        try {
            int hour = Integer.parseInt(m.group(1));
            int minute = Integer.parseInt(m.group(2));
            String ampm = m.group(3);
            if (minute < 0 || minute > 59 || hour < 0 || hour > 23) {
                return "1200PM";
            }
            if (ampm != null && !ampm.isEmpty()) {
                int hour12 = hour % 12;
                if (hour12 == 0) {
                    hour12 = 12;
                }
                return String.format(Locale.US, "%02d%02d%s", hour12, minute, ampm.toUpperCase(Locale.US));
            }
            String resolvedAmPm = (hour >= 12) ? "PM" : "AM";
            int hour12 = hour % 12;
            if (hour12 == 0) {
                hour12 = 12;
            }
            return String.format(Locale.US, "%02d%02d%s", hour12, minute, resolvedAmPm);
        } catch (NumberFormatException e) {
            return "1200PM";
        }
    }

    private static final Pattern WORD_LEFT = Pattern.compile("\\bleft\\b");
    private static final Pattern WORD_RIGHT = Pattern.compile("\\bright\\b");

    public static int mapInstructionToTurnIcon(String instruction) {
        if (instruction == null || instruction.isEmpty()) {
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
        }
        String lower = normalizeSpaces(instruction).toLowerCase(Locale.US);

        if (lower.startsWith("starting navigation") || containsWord(lower, "rerouting")) {
            return SuzukiPacketBuilder.TurnIcon.NONE;
        }
        if (containsWord(lower, "arrive")
                || containsWord(lower, "arrived")
                || lower.contains("your destination")
                || lower.startsWith("destination")) {
            return SuzukiPacketBuilder.TurnIcon.DESTINATION;
        }
        if (containsWord(lower, "roundabout")
                || containsWord(lower, "rotary")
                || lower.contains("traffic circle")) {
            return mapRoundaboutExit(lower);
        }
        if (lower.contains("u-turn") || containsWord(lower, "uturn") || lower.contains("u turn")) {
            if (hasLeft(lower)) {
                return SuzukiPacketBuilder.TurnIcon.U_TURN;
            }
            return SuzukiPacketBuilder.TurnIcon.U_TURN_ALT;
        }
        if (containsWord(lower, "fork")) {
            if (lower.contains("sharp left")) {
                return SuzukiPacketBuilder.TurnIcon.FORK_SHARP_LEFT;
            }
            if (lower.contains("sharp right")) {
                return SuzukiPacketBuilder.TurnIcon.FORK_SHARP_RIGHT;
            }
            if (hasLeft(lower)) {
                return SuzukiPacketBuilder.TurnIcon.FORK_SLIGHT_LEFT;
            }
            if (hasRight(lower)) {
                return SuzukiPacketBuilder.TurnIcon.FORK_SLIGHT_RIGHT;
            }
            return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
        }
        if (containsWord(lower, "merge")) {
            if (hasLeft(lower)) {
                return SuzukiPacketBuilder.TurnIcon.MERGE_LEFT;
            }
            if (hasRight(lower)) {
                return SuzukiPacketBuilder.TurnIcon.MERGE_RIGHT;
            }
        }
        if (isRampOrExitInstruction(lower)) {
            if (hasLeft(lower)) {
                return SuzukiPacketBuilder.TurnIcon.RAMP_LEFT;
            }
            if (hasRight(lower)) {
                return SuzukiPacketBuilder.TurnIcon.RAMP_RIGHT;
            }
            return SuzukiPacketBuilder.TurnIcon.RAMP_DEFAULT;
        }
        if (lower.contains("sharp left")) {
            return SuzukiPacketBuilder.TurnIcon.SHARP_LEFT;
        }
        if (lower.contains("sharp right")) {
            return SuzukiPacketBuilder.TurnIcon.SHARP_RIGHT;
        }
        if (lower.contains("slight left")
                || lower.contains("slightly left")
                || lower.contains("keep left")
                || lower.contains("bear left")
                || lower.contains("stay left")) {
            return SuzukiPacketBuilder.TurnIcon.SLIGHT_LEFT;
        }
        if (lower.contains("slight right")
                || lower.contains("slightly right")
                || lower.contains("keep right")
                || lower.contains("bear right")
                || lower.contains("stay right")) {
            return SuzukiPacketBuilder.TurnIcon.SLIGHT_RIGHT;
        }
        if (hasLeft(lower)) {
            return SuzukiPacketBuilder.TurnIcon.TURN_LEFT;
        }
        if (hasRight(lower)) {
            return SuzukiPacketBuilder.TurnIcon.TURN_RIGHT;
        }
        if (containsWord(lower, "ferry")) {
            return SuzukiPacketBuilder.TurnIcon.FERRY;
        }
        return SuzukiPacketBuilder.TurnIcon.STRAIGHT;
    }

    private static boolean isRampOrExitInstruction(String lower) {
        return containsWord(lower, "ramp")
                || lower.contains("off-ramp")
                || lower.contains("on-ramp")
                || lower.contains("take exit")
                || lower.contains("take the exit")
                || lower.contains("exit onto")
                || lower.contains("exit toward");
    }

    private static boolean hasLeft(String lower) {
        return WORD_LEFT.matcher(lower).find();
    }

    private static boolean hasRight(String lower) {
        return WORD_RIGHT.matcher(lower).find();
    }

    private static boolean containsWord(String text, String word) {
        int idx = text.indexOf(word);
        while (idx >= 0) {
            boolean startOk = idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1));
            int end = idx + word.length();
            boolean endOk = end == text.length() || !Character.isLetterOrDigit(text.charAt(end));
            if (startOk && endOk) {
                return true;
            }
            idx = text.indexOf(word, idx + 1);
        }
        return false;
    }

    private static int mapRoundaboutExit(String lower) {
        // Cluster segments 20..26 encode CW clock angles (7:30..4:30); align 4-way exits visually
        if (lower.contains("1st") || lower.contains("exit 1")) {
            return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_2; // 21 (9:00 left)
        }
        if (lower.contains("2nd") || lower.contains("exit 2")) {
            return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_4; // 23 (12:00 straight)
        }
        if (lower.contains("3rd") || lower.contains("exit 3")) {
            return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_6; // 25 (3:00 right)
        }
        if (lower.contains("4th") || lower.contains("exit 4")
                || lower.contains("5th") || lower.contains("exit 5")
                || lower.contains("6th") || lower.contains("exit 6")
                || lower.contains("7th") || lower.contains("exit 7")
                || lower.contains("8th") || lower.contains("exit 8")
                || lower.contains("9th") || lower.contains("exit 9")
                || lower.contains("10th") || lower.contains("exit 10")) {
            return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_EXIT_7; // 26 (4:30 sharp right / loop)
        }
        return SuzukiPacketBuilder.TurnIcon.ROUNDABOUT_ENTER;
    }

    public static String normalizeSpaces(String s) {
        return s == null ? "" : s.replace('\u00a0', ' ').replace('\u202f', ' ').replace('\u2007', ' ').trim();
    }

    private static String charSeqToString(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    private static String joinFallbackTexts(List<String> texts, int startIndex) {
        if (texts == null || startIndex >= texts.size()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = startIndex; i < texts.size(); i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(texts.get(i));
        }
        return sb.toString();
    }

    private static List<String> extractRemoteViewTexts(Context context, Notification n) {
        List<String> out = new ArrayList<>();
        if (context == null || n == null) {
            return out;
        }
        RemoteViews rv = n.bigContentView != null ? n.bigContentView : n.contentView;
        if (rv == null || rv.getPackage() == null) {
            return out;
        }
        try {
            Context targetCtx = context.createPackageContext(rv.getPackage(), Context.CONTEXT_IGNORE_SECURITY);
            View root = rv.apply(targetCtx, new FrameLayout(targetCtx));
            collectVisibleTexts(root, out);
        } catch (Throwable t) {
            DebugLogger.w("GMapsParser", "RemoteViews apply failed: "
                    + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
        return out;
    }

    private static void collectVisibleTexts(View view, List<String> out) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            CharSequence t = ((TextView) view).getText();
            if (t != null && t.length() > 0) {
                out.add(t.toString());
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                collectVisibleTexts(vg.getChildAt(i), out);
            }
        }
    }
}
