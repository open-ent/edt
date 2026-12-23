package fr.cgi.edt.ical;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import net.fortuna.ical4j.data.CalendarBuilder;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.Component;
import net.fortuna.ical4j.model.component.VEvent;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IcalSerializerTest {

    private static final Instant NOW = Instant.parse("2025-06-01T10:00:00Z");

    private JsonObject course(String id, String start, String end) {
        return new JsonObject().put("_id", id).put("startDate", start).put("endDate", end)
                .put("subject", new JsonObject().put("name", "MATHEMATIQUES"))
                .put("roomLabels", new JsonArray().add("Salle 12, bât. A"))
                .put("classes", new JsonArray().add("401"));
    }

    private Calendar relire(String ics) throws Exception {
        return new CalendarBuilder().build(new StringReader(ics));
    }

    @Test
    void fichierRelisibleParIcal4jEtUnVeventParCours() throws Exception {
        // 3 occurrences d'un même cours hebdomadaire (récurrence déjà développée en amont).
        final JsonArray courses = new JsonArray()
                .add(course("c1", "2025-09-01T08:00:00", "2025-09-01T09:00:00"))
                .add(course("c1", "2025-09-08T08:00:00", "2025-09-08T09:00:00"))
                .add(course("c1", "2025-09-15T08:00:00", "2025-09-15T09:00:00"));
        final Calendar cal = relire(IcalSerializer.serialize(courses, NOW));
        final List<?> events = cal.getComponents(Component.VEVENT);
        assertEquals(3, events.size());
        assertEquals(1, cal.getComponents(Component.VTIMEZONE).size());
    }

    @Test
    void coursDeHuitHeuresEnEteExporteAvecLeBonDecalage() throws Exception {
        // 4 septembre : heure d'été (UTC+2) → 08:00 à Paris = 06:00 UTC.
        final Calendar cal = relire(IcalSerializer.serialize(
                new JsonArray().add(course("c1", "2025-09-04T08:00:00", "2025-09-04T09:00:00")), NOW));
        final VEvent event = (VEvent) cal.getComponents(Component.VEVENT).get(0);
        assertEquals(Instant.parse("2025-09-04T06:00:00Z"), event.getStartDate().getDate().toInstant());
        assertTrue(IcalSerializer.serialize(
                new JsonArray().add(course("c1", "2025-09-04T08:00:00", "2025-09-04T09:00:00")), NOW)
                .contains("DTSTART;TZID=Europe/Paris:20250904T080000"));
    }

    @Test
    void coursDeHuitHeuresEnHiverExporteAvecLeBonDecalage() throws Exception {
        // 15 janvier : heure d'hiver (UTC+1) → 08:00 à Paris = 07:00 UTC.
        final Calendar cal = relire(IcalSerializer.serialize(
                new JsonArray().add(course("c1", "2026-01-15T08:00:00", "2026-01-15T09:00:00")), NOW));
        final VEvent event = (VEvent) cal.getComponents(Component.VEVENT).get(0);
        assertEquals(Instant.parse("2026-01-15T07:00:00Z"), event.getStartDate().getDate().toInstant());
    }

    @Test
    void dateAvecDecalageConvertieEnHeureDeParis() {
        // 06:00 UTC en été = 08:00 à Paris.
        assertEquals("2025-09-04T08:00", IcalSerializer.parse("2025-09-04T06:00:00.000Z").toString());
        assertEquals("2025-09-04T08:00", IcalSerializer.parse("2025-09-04T08:00:00+02:00").toString());
        assertEquals("2025-09-04T08:00", IcalSerializer.parse("2025-09-04T08:00:00").toString());
    }

    @Test
    void champsEchappesEtTexteAccentueConserve() throws Exception {
        final Calendar cal = relire(IcalSerializer.serialize(
                new JsonArray().add(course("c1", "2025-09-04T08:00:00", "2025-09-04T09:00:00")), NOW));
        final VEvent event = (VEvent) cal.getComponents(Component.VEVENT).get(0);
        assertEquals("Salle 12, bât. A", event.getLocation().getValue());
        assertEquals("MATHEMATIQUES", event.getSummary().getValue());
        assertEquals("a\\,b\\;c\\\\d\\n", IcalSerializer.escape("a,b;c\\d\n"));
    }

    @Test
    void lignesLonguesReplieesA75OctetsSansCouperUnCaractere() throws Exception {
        final String longTitle = String.join(" ", java.util.Collections.nCopies(30, "Éducation"));
        final JsonObject c = course("c1", "2025-09-04T08:00:00", "2025-09-04T09:00:00")
                .put("exceptionnal", longTitle);
        final String ics = IcalSerializer.serialize(new JsonArray().add(c), NOW);
        for (String line : ics.split("\r\n")) {
            assertTrue(line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 75, "ligne trop longue : " + line);
        }
        final VEvent event = (VEvent) relire(ics).getComponents(Component.VEVENT).get(0);
        assertEquals(longTitle, event.getSummary().getValue());
    }

    @Test
    void coursAuxDatesIllisiblesIgnoresEtListeVideValide() throws Exception {
        final JsonArray courses = new JsonArray()
                .add(new JsonObject().put("_id", "x").put("startDate", "n'importe quoi").put("endDate", "?"))
                .add(course("c2", "2025-09-04T08:00:00", "2025-09-04T09:00:00"));
        assertEquals(1, relire(IcalSerializer.serialize(courses, NOW)).getComponents(Component.VEVENT).size());
        assertEquals(0, relire(IcalSerializer.serialize(new JsonArray(), NOW)).getComponents(Component.VEVENT).size());
    }

    @Test
    void uidStableEtDistinctParOccurrence() {
        final String ics = IcalSerializer.serialize(new JsonArray()
                .add(course("c1", "2025-09-01T08:00:00", "2025-09-01T09:00:00"))
                .add(course("c1", "2025-09-08T08:00:00", "2025-09-08T09:00:00")), NOW);
        assertTrue(ics.contains("UID:c1-20250901T080000@edt.open-ent"));
        assertTrue(ics.contains("UID:c1-20250908T080000@edt.open-ent"));
        assertEquals(ZoneOffset.UTC, NOW.atOffset(ZoneOffset.UTC).getOffset());
    }
}
