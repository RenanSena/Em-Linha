package pt.emlinha.network.internal;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import pt.emlinha.network.internal.gtfs.GtfsFeed.Calendar;
import pt.emlinha.network.internal.gtfs.GtfsFeed.CalendarDate;

/**
 * Answers whether a GTFS service runs on a date: {@code calendar_dates} exceptions win over {@code calendar}.
 *
 * <p>With the development shift enabled, a date after the feed's last {@code calendar.end_date} is evaluated
 * as the same weekday the smallest whole number of weeks back that lands inside the feed, so an expired feed
 * keeps producing a realistic schedule.
 */
final class ServiceCalendar {

    private record Weekly(LocalDate start, LocalDate end, Set<DayOfWeek> days) {

        boolean covers(LocalDate date) {
            return !date.isBefore(start) && !date.isAfter(end) && days.contains(date.getDayOfWeek());
        }
    }

    private record ServiceDay(String serviceId, LocalDate date) {
    }

    private final Map<String, Weekly> weekly = new HashMap<>();
    private final Map<ServiceDay, Boolean> exceptions = new HashMap<>();
    private final Optional<LocalDate> shiftAfter;

    ServiceCalendar(List<Calendar> calendars, List<CalendarDate> calendarDates, boolean devCalendarShift) {
        for (Calendar calendar : calendars) {
            weekly.put(calendar.serviceId(), new Weekly(calendar.startDate(), calendar.endDate(), days(calendar)));
        }
        for (CalendarDate exception : calendarDates) {
            exceptions.put(new ServiceDay(exception.serviceId(), exception.date()), exception.added());
        }
        this.shiftAfter = devCalendarShift
                ? calendars.stream().map(Calendar::endDate).max(LocalDate::compareTo)
                : Optional.empty();
    }

    boolean runs(String serviceId, LocalDate date) {
        LocalDate effective = shifted(date);
        Boolean exception = exceptions.get(new ServiceDay(serviceId, effective));
        if (exception != null) {
            return exception;
        }
        Weekly calendar = weekly.get(serviceId);
        return calendar != null && calendar.covers(effective);
    }

    private LocalDate shifted(LocalDate date) {
        return shiftAfter.filter(date::isAfter)
                .map(lastDay -> date.minusWeeks((long) Math.ceil(ChronoUnit.DAYS.between(lastDay, date) / 7.0)))
                .orElse(date);
    }

    private static Set<DayOfWeek> days(Calendar calendar) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        addIf(days, calendar.monday(), DayOfWeek.MONDAY);
        addIf(days, calendar.tuesday(), DayOfWeek.TUESDAY);
        addIf(days, calendar.wednesday(), DayOfWeek.WEDNESDAY);
        addIf(days, calendar.thursday(), DayOfWeek.THURSDAY);
        addIf(days, calendar.friday(), DayOfWeek.FRIDAY);
        addIf(days, calendar.saturday(), DayOfWeek.SATURDAY);
        addIf(days, calendar.sunday(), DayOfWeek.SUNDAY);
        return days;
    }

    private static void addIf(Set<DayOfWeek> days, boolean flag, DayOfWeek day) {
        if (flag) {
            days.add(day);
        }
    }
}
