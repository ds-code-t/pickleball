package tools.dscode.store.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Comparator;

/** Filters applied by {@link DashboardSource}. Empty means no filter. */
public record DashboardQuery(
        String from,
        String to,
        String status,
        String feature,
        String runId,
        String entity,
        String text
) {
    public DashboardQuery {
        from = blank(from);
        to = blank(to);
        status = blank(status);
        feature = blank(feature);
        runId = blank(runId);
        entity = blank(entity);
        text = blank(text);
    }

    public static DashboardQuery all() {
        return new DashboardQuery("", "", "", "", "", "", "");
    }

    static final Comparator<String> TIME_ORDER = Comparator.nullsFirst(DashboardQuery::compareTimes);

    private static int compareTimes(String left, String right) {
        if (left.equals(right)) return 0;
        Instant a = instant(left);
        Instant b = instant(right);
        if (a != null && b != null) return a.compareTo(b);
        if (a == null && b == null) return left.compareTo(right);
        return a == null ? -1 : 1;
    }

    private static Instant instant(String value) {
        try {
            if (value.length() == 10) return LocalDate.parse(value).atStartOfDay().toInstant(ZoneOffset.UTC);
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private static String blank(String value) {
        return value == null ? "" : value.trim();
    }
}
