package pt.emlinha.network.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Calendar;
import pt.emlinha.network.internal.gtfs.GtfsFeed.CalendarDate;

class ServiceCalendarTest {

    /** Weekdays only; the feed ends on Sunday 2025-12-28. */
    private static final List<Calendar> WEEKDAYS = List.of(new Calendar("svc", true, true, true, true, true,
            false, false, LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 28)));

    @Test
    void devShiftPreservesWeekday() {
        ServiceCalendar shifted = new ServiceCalendar(WEEKDAYS, List.of(), true);
        ServiceCalendar plain = new ServiceCalendar(WEEKDAYS, List.of(), false);

        // 352 days after the end -> ceil(352 / 7) = 51 weeks back -> Tuesday 2025-12-23.
        assertThat(shifted.runs("svc", LocalDate.of(2026, 12, 15)))
                .isEqualTo(shifted.runs("svc", LocalDate.of(2025, 12, 23)))
                .isTrue();
        assertThat(shifted.runs("svc", LocalDate.of(2026, 12, 19))).isFalse();
        assertThat(plain.runs("svc", LocalDate.of(2026, 12, 15))).isFalse();
    }

    @Test
    void exceptionsOverrideCalendar() {
        ServiceCalendar calendar = new ServiceCalendar(WEEKDAYS, List.of(
                new CalendarDate("svc", LocalDate.of(2025, 12, 23), false),
                new CalendarDate("svc", LocalDate.of(2025, 12, 27), true)), false);

        assertThat(calendar.runs("svc", LocalDate.of(2025, 12, 22))).isTrue();
        assertThat(calendar.runs("svc", LocalDate.of(2025, 12, 23))).isFalse();
        assertThat(calendar.runs("svc", LocalDate.of(2025, 12, 27))).isTrue();
        assertThat(calendar.runs("svc", LocalDate.of(2024, 12, 23))).isFalse();
        assertThat(calendar.runs("unknown", LocalDate.of(2025, 12, 22))).isFalse();
    }

    @Test
    void devShiftAppliesExceptionsOfShiftedDate() {
        ServiceCalendar shifted = new ServiceCalendar(WEEKDAYS, List.of(
                new CalendarDate("svc", LocalDate.of(2025, 12, 23), false)), true);

        assertThat(shifted.runs("svc", LocalDate.of(2026, 12, 15))).isFalse();
    }
}
