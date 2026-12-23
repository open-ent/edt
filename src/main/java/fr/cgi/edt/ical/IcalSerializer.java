package fr.cgi.edt.ical;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Sérialise des cours (occurrences déjà développées par le service des cours) en fichier
 * iCalendar (RFC 5545), sans dépendance externe. Les heures sont écrites en heure de Paris
 * avec leur définition de fuseau (VTIMEZONE), pour que l'agenda applique lui-même l'heure d'été.
 *
 * Ex. un cours « 2025-09-04T08:00:00 » devient
 * {@code DTSTART;TZID=Europe/Paris:20250904T080000}.
 */
public final class IcalSerializer {

    public static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final String CRLF = "\r\n";

    private IcalSerializer() {
    }

    /**
     * @param courses occurrences de cours (JSON : startDate, endDate, subject, roomLabels…)
     * @param now     instant d'export (DTSTAMP) ; paramètre pour rendre le test déterministe
     * @return contenu du fichier .ics, lignes séparées par CRLF
     */
    public static String serialize(JsonArray courses, Instant now) {
        final List<String> lines = new ArrayList<>();
        lines.add("BEGIN:VCALENDAR");
        lines.add("VERSION:2.0");
        lines.add("PRODID:-//Open ENT//Emploi du temps//FR");
        lines.add("CALSCALE:GREGORIAN");
        lines.add("METHOD:PUBLISH");
        lines.add("X-WR-TIMEZONE:Europe/Paris");
        lines.addAll(timezone());
        final String stamp = UTC.format(now.atOffset(ZoneOffset.UTC));
        for (int i = 0; i < courses.size(); i++) {
            final JsonObject course = courses.getJsonObject(i);
            final LocalDateTime start = parse(course.getString("startDate"));
            final LocalDateTime end = parse(course.getString("endDate"));
            if (start == null || end == null) continue; // cours aux dates illisibles : ignoré
            lines.add("BEGIN:VEVENT");
            lines.add("UID:" + uid(course, start) + "@edt.open-ent");
            lines.add("DTSTAMP:" + stamp);
            lines.add("DTSTART;TZID=Europe/Paris:" + LOCAL.format(start));
            lines.add("DTEND;TZID=Europe/Paris:" + LOCAL.format(end));
            lines.add("SUMMARY:" + escape(title(course)));
            final String room = join(course.getJsonArray("roomLabels"));
            if (!room.isEmpty()) lines.add("LOCATION:" + escape(room));
            final String description = description(course);
            if (!description.isEmpty()) lines.add("DESCRIPTION:" + escape(description));
            lines.add("END:VEVENT");
        }
        lines.add("END:VCALENDAR");
        final StringBuilder out = new StringBuilder();
        for (String line : lines) out.append(fold(line)).append(CRLF);
        return out.toString();
    }

    /**
     * Date du cours en heure de Paris. Sans décalage (cas courant, ex. « 2025-09-04T08:00:00 »)
     * la valeur est déjà l'heure de Paris ; avec décalage (« …Z », « …+02:00 ») elle y est convertie.
     * Renvoie null si illisible.
     */
    static LocalDateTime parse(String value) {
        if (value == null || value.length() < 16) return null;
        try {
            final String v = value.trim().replace(' ', 'T');
            if (v.endsWith("Z") || v.matches(".*[+-]\\d{2}:?\\d{2}$") && v.length() > 19) {
                return OffsetDateTime.parse(v.matches(".*[+-]\\d{4}$") ? v.substring(0, v.length() - 2) + ":" + v.substring(v.length() - 2) : v)
                        .atZoneSameInstant(PARIS).toLocalDateTime();
            }
            return LocalDateTime.parse(v.length() > 19 ? v.substring(0, 19) : v);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String title(JsonObject course) {
        final String custom = course.getString("exceptionnal");
        if (custom != null && !custom.isEmpty()) return custom;
        final Object subject = course.getValue("subject");
        if (subject instanceof JsonObject && ((JsonObject) subject).getString("name") != null) {
            return ((JsonObject) subject).getString("name");
        }
        if (subject instanceof String && !((String) subject).isEmpty()) return (String) subject;
        final String label = course.getString("subjectLabel");
        return label != null && !label.isEmpty() ? label : "Cours";
    }

    /** Ex. « Classes : 401, 402 — Enseignants : DUPONT Jean ». */
    private static String description(JsonObject course) {
        final List<String> parts = new ArrayList<>();
        final String audiences = join(course.getJsonArray("classes"), course.getJsonArray("groups"));
        if (!audiences.isEmpty()) parts.add("Classes : " + audiences);
        final JsonArray teachers = course.getJsonArray("teachers");
        final List<String> names = new ArrayList<>();
        if (teachers != null) {
            for (int i = 0; i < teachers.size(); i++) {
                final Object t = teachers.getValue(i);
                if (t instanceof JsonObject) {
                    final String n = ((JsonObject) t).getString("displayName");
                    if (n != null && !n.isEmpty()) names.add(n);
                } else if (t instanceof String && !((String) t).isEmpty()) {
                    names.add((String) t);
                }
            }
        }
        if (!names.isEmpty()) parts.add("Enseignants : " + String.join(", ", names));
        return String.join(" — ", parts);
    }

    private static String join(JsonArray... arrays) {
        final List<String> values = new ArrayList<>();
        for (JsonArray array : arrays) {
            if (array == null) continue;
            for (int i = 0; i < array.size(); i++) {
                final Object v = array.getValue(i);
                if (v != null && !v.toString().isEmpty()) values.add(v.toString());
            }
        }
        return String.join(", ", values);
    }

    /** Identifiant stable : une même occurrence garde son UID d'un export à l'autre. */
    private static String uid(JsonObject course, LocalDateTime start) {
        final String id = course.getString("_id", "cours");
        return id + "-" + LOCAL.format(start);
    }

    /** Échappement RFC 5545 : \ ; , et retours à la ligne. Ex. « Salle 1, bât. A » → « Salle 1\, bât. A ». */
    static String escape(String text) {
        return text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,")
                .replace("\r\n", "\\n").replace("\n", "\\n");
    }

    /**
     * Repli des lignes à 75 octets (RFC 5545 §3.1) : la suite commence par une espace.
     * Ne coupe jamais au milieu d'un caractère UTF-8 (ex. « é » = 2 octets).
     */
    static String fold(String line) {
        if (line.getBytes(StandardCharsets.UTF_8).length <= 75) return line;
        final StringBuilder out = new StringBuilder();
        int bytes = 0;
        int limit = 75;
        for (int i = 0; i < line.length(); ) {
            final int cp = line.codePointAt(i);
            final int size = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > limit) {
                out.append(CRLF).append(' ');
                bytes = 1; // l'espace de continuation compte dans les 75 octets
                limit = 75;
            }
            out.appendCodePoint(cp);
            bytes += size;
            i += Character.charCount(cp);
        }
        return out.toString();
    }

    /** Définition du fuseau Europe/Paris : heure d'été (dernier dimanche de mars) et d'hiver (d'octobre). */
    private static List<String> timezone() {
        final List<String> l = new ArrayList<>();
        l.add("BEGIN:VTIMEZONE");
        l.add("TZID:Europe/Paris");
        l.add("BEGIN:DAYLIGHT");
        l.add("TZOFFSETFROM:+0100");
        l.add("TZOFFSETTO:+0200");
        l.add("TZNAME:CEST");
        l.add("DTSTART:19700329T020000");
        l.add("RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU");
        l.add("END:DAYLIGHT");
        l.add("BEGIN:STANDARD");
        l.add("TZOFFSETFROM:+0200");
        l.add("TZOFFSETTO:+0100");
        l.add("TZNAME:CET");
        l.add("DTSTART:19701025T030000");
        l.add("RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU");
        l.add("END:STANDARD");
        l.add("END:VTIMEZONE");
        return l;
    }
}
