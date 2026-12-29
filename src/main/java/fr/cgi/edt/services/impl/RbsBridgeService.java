package fr.cgi.edt.services.impl;

import fr.cgi.edt.Edt;
import fr.cgi.edt.core.constants.Field;
import fr.wseduc.mongodb.MongoDb;
import fr.wseduc.mongodb.MongoUpdateBuilder;
import io.vertx.core.AsyncResult;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.EventBus;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.core.logging.Logger;
import io.vertx.core.logging.LoggerFactory;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Synchronise les réservations RBS quand EDT crée ou modifie un créneau
 * avec des ressources RBS associées (rbsResourceIds).
 * <p>
 * Pour chaque cours portant un rbsResourceIds non-vide, envoie un message
 * "save-bookings" sur le bus net.atos.entng.rbs.
 */
public class RbsBridgeService {

    private static final Logger log = LoggerFactory.getLogger(RbsBridgeService.class);
    private static final String RBS_BUS     = "net.atos.entng.rbs";
    private static final String RBS_IANA    = "Europe/Paris";
    private static final ZoneId ZONE        = ZoneId.of(RBS_IANA);
    private static final DateTimeFormatter EDT_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private static final Map<DayOfWeek, String> FRENCH_DAY_LABELS = new EnumMap<>(DayOfWeek.class);
    static {
        FRENCH_DAY_LABELS.put(DayOfWeek.MONDAY, "lundi");
        FRENCH_DAY_LABELS.put(DayOfWeek.TUESDAY, "mardi");
        FRENCH_DAY_LABELS.put(DayOfWeek.WEDNESDAY, "mercredi");
        FRENCH_DAY_LABELS.put(DayOfWeek.THURSDAY, "jeudi");
        FRENCH_DAY_LABELS.put(DayOfWeek.FRIDAY, "vendredi");
        FRENCH_DAY_LABELS.put(DayOfWeek.SATURDAY, "samedi");
        FRENCH_DAY_LABELS.put(DayOfWeek.SUNDAY, "dimanche");
    }

    private RbsBridgeService() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * Builds RBS save-bookings messages for every course that carries rbsResourceIds and sends
     * them on the event bus. Contrairement à l'ancienne version fire-and-forget, attend la fin de
     * tous les appels et renvoie la liste des cours ayant eu au moins une ressource refusée
     * (conflit de créneau) — pour que le contrôleur puisse le signaler à l'enseignant au lieu
     * d'échouer silencieusement.
     *
     * @param eb      Vert.x EventBus
     * @param courses array of EDT course JsonObjects (as received by create/update)
     * @param userId  OpenENT user ID that will own the bookings
     * @return {@link Future<JsonArray>} tableau de {courseId, conflictResourceIds:[...]}, un
     *         élément par cours ayant au moins une ressource non réservée.
     */
    public static Future<JsonArray> syncBookings(EventBus eb, JsonArray courses, String userId) {
        Promise<JsonArray> promise = Promise.promise();
        JsonArray conflicts = new JsonArray();

        List<JsonObject> coursesToSync = new ArrayList<>();
        if (eb != null && courses != null && userId != null) {
            for (int i = 0; i < courses.size(); i++) {
                Object raw = courses.getValue(i);
                if (!(raw instanceof JsonObject)) continue;
                JsonObject course = (JsonObject) raw;
                JsonArray ids = course.getJsonArray(Field.RBS_RESOURCE_IDS, null);
                if (ids != null && !ids.isEmpty()) coursesToSync.add(course);
            }
        }
        if (coursesToSync.isEmpty()) {
            promise.complete(conflicts);
            return promise.future();
        }

        AtomicInteger remaining = new AtomicInteger(coursesToSync.size());
        Runnable checkDone = () -> {
            if (remaining.decrementAndGet() == 0) promise.complete(conflicts);
        };

        for (JsonObject course : coursesToSync) {
            JsonArray rbsResourceIds = course.getJsonArray(Field.RBS_RESOURCE_IDS);
            String courseId = course.getString(Field._ID);
            String startStr = course.getString(Field.STARTDATE);
            String endStr   = course.getString(Field.ENDDATE);
            if (startStr == null || endStr == null) { checkDone.run(); continue; }

            long startEpoch, endEpoch;
            String bookingReason;
            try {
                LocalDateTime start = LocalDateTime.parse(startStr, EDT_FMT);
                LocalDateTime end = LocalDateTime.parse(endStr, EDT_FMT);
                startEpoch = start.atZone(ZONE).toEpochSecond();
                endEpoch   = end.atZone(ZONE).toEpochSecond();
                // Motif lisible par l'utilisateur final dans RBS (jamais le sigle "EDT" — cf.
                // feedback : les sigles de modules ne veulent rien dire pour un utilisateur).
                bookingReason = "Cours de l'Emploi du temps, le " + FRENCH_DAY_LABELS.get(start.getDayOfWeek())
                        + " de " + start.toLocalTime() + " à " + end.toLocalTime();
            } catch (DateTimeParseException e) {
                log.warn("[EDT@RbsBridgeService] Cannot parse dates '" + startStr + "'/'" + endStr + "': " + e.getMessage());
                checkDone.run();
                continue;
            }

            JsonArray slots = new JsonArray().add(
                    new JsonObject()
                            .put("start_date", startEpoch)
                            .put("end_date",   endEpoch)
                            .put("iana",       RBS_IANA)
            );

            JsonArray bookings = new JsonArray();
            JsonArray requestedResourceIds = new JsonArray();
            for (int j = 0; j < rbsResourceIds.size(); j++) {
                Integer resourceId = rbsResourceIds.getInteger(j);
                if (resourceId == null) continue;
                requestedResourceIds.add(resourceId);
                bookings.add(new JsonObject()
                        .put("resource",       new JsonObject().put("id", resourceId))
                        .put("slots",          slots)
                        .put("booking_reason", bookingReason)
                        .put("iana",           RBS_IANA)
                );
            }

            if (bookings.isEmpty()) { checkDone.run(); continue; }

            JsonObject msg = new JsonObject()
                    .put("action",   "save-bookings")
                    .put("userId",   userId)
                    .put("bookings", bookings);

            eb.request(RBS_BUS, msg, reply -> {
                if (reply.failed()) {
                    log.error("[EDT@RbsBridgeService] RBS bus error for course " + courseId + ": " + reply.cause().getMessage());
                    if (courseId != null) {
                        conflicts.add(new JsonObject().put("courseId", courseId).put("conflictResourceIds", requestedResourceIds));
                    }
                    checkDone.run();
                    return;
                }
                log.info("[EDT@RbsBridgeService] RBS bookings synced for course " + courseId);
                // La réponse "save-bookings" porte les réservations réellement créées (avec leur
                // id ET leur resource_id) — on compare aux ressources demandées pour détecter les
                // conflits (WHERE NOT EXISTS côté RBS, silencieux sinon), et on persiste les
                // bookingIds obtenus pour pouvoir les supprimer plus tard ("delete-bookings").
                JsonArray created = extractCreatedBookings((JsonObject) reply.result().body());
                JsonArray bookingIds = new JsonArray();
                JsonArray succeededResourceIds = new JsonArray();
                for (int k = 0; k < created.size(); k++) {
                    JsonObject b = created.getJsonObject(k);
                    Integer bookingId = b.getInteger("id");
                    if (bookingId != null) bookingIds.add(bookingId);
                    Integer rid = b.getInteger("resource_id");
                    if (rid != null) succeededResourceIds.add(rid);
                }

                JsonArray conflictResourceIds = new JsonArray();
                for (int j = 0; j < requestedResourceIds.size(); j++) {
                    Integer rid = requestedResourceIds.getInteger(j);
                    if (!succeededResourceIds.contains(rid)) conflictResourceIds.add(rid);
                }
                if (!conflictResourceIds.isEmpty() && courseId != null) {
                    conflicts.add(new JsonObject().put("courseId", courseId).put("conflictResourceIds", conflictResourceIds));
                }

                // Toujours persister, même vide : sinon le cours garde les ids de réservations
                // supprimées juste avant (modification d'un cours dont la salle est prise ailleurs).
                if (courseId == null) { checkDone.run(); return; }

                MongoUpdateBuilder update = new MongoUpdateBuilder();
                update.set(Field.RBS_BOOKING_IDS, bookingIds);
                MongoDb.getInstance().update(Edt.EDT_COLLECTION, new JsonObject().put(Field._ID, courseId), update.build(),
                        res -> {
                            if (!"ok".equals(res.body().getString("status"))) {
                                log.error("[EDT@RbsBridgeService] Failed to persist rbsBookingIds on course " + courseId);
                            }
                            checkDone.run();
                        });
            });
        }

        return promise.future();
    }

    /**
     * Supprime des réservations RBS déjà créées (ids de réservation, pas de ressource) —
     * symétrique de {@link #syncBookings}, à appeler à la suppression d'un cours ou quand ses
     * rbsResourceIds changent/disparaissent, pour ne pas laisser de réservation orpheline.
     *
     * @param eb        Vert.x EventBus
     * @param bookingIds ids de réservations RBS à supprimer (JsonArray d'Integer)
     * @param userId    utilisateur agissant (doit être propriétaire des réservations côté RBS)
     */
    public static void deleteBookings(EventBus eb, JsonArray bookingIds, String userId) {
        deleteBookingsThen(eb, bookingIds, userId);
    }

    /**
     * Comme {@link #deleteBookings}, mais signale la fin de la suppression (succès ou échec) :
     * à attendre avant de recréer les réservations d'un cours modifié, sinon la nouvelle
     * réservation bute sur l'ancienne. Ex. cours 16:15-17:00 allongé à 17:30 dans la même salle.
     */
    public static Future<Void> deleteBookingsThen(EventBus eb, JsonArray bookingIds, String userId) {
        Promise<Void> done = Promise.promise();
        if (eb == null || bookingIds == null || bookingIds.isEmpty() || userId == null) {
            done.complete();
            return done.future();
        }

        JsonObject msg = new JsonObject()
                .put("action",   "delete-bookings")
                .put("userId",   userId)
                .put("bookings", bookingIds);

        eb.request(RBS_BUS, msg, reply -> {
            if (reply.failed()) {
                log.error("[EDT@RbsBridgeService] RBS delete-bookings error: " + reply.cause().getMessage());
            } else {
                log.info("[EDT@RbsBridgeService] RBS bookings deleted: " + bookingIds);
            }
            done.complete();
        });
        return done.future();
    }

    /**
     * Liste, sans filtrage par droits RBS, les types et ressources RBS d'une structure — pour
     * peupler un sélecteur de salle accessible à n'importe quel enseignant, même sans droit RBS.
     *
     * @param eb          Vert.x EventBus
     * @param structureId id de la structure
     * @return {@link Future<JsonObject>} {types:[...], resources:[...]}
     */
    public static Future<JsonObject> listResourcesForStructure(EventBus eb, String structureId) {
        Promise<JsonObject> promise = Promise.promise();
        if (eb == null || structureId == null) {
            promise.complete(new JsonObject().put("types", new JsonArray()).put("resources", new JsonArray()));
            return promise.future();
        }

        JsonObject msg = new JsonObject()
                .put("action",      "list-resources")
                .put("structureId", structureId);

        eb.request(RBS_BUS, msg, (AsyncResult<Message<Object>> reply) -> {
            if (reply.failed()) {
                log.error("[EDT@RbsBridgeService] RBS list-resources error: " + reply.cause().getMessage());
                promise.fail(reply.cause());
                return;
            }
            promise.complete((JsonObject) reply.result().body());
        });

        return promise.future();
    }

    /**
     * Réservations RBS qui occupent réellement les ressources données sur un créneau (heure de
     * Paris), en un seul appel. Ex. ([12, 15], "2026-11-16T10:00:00", "2026-11-16T11:00:00")
     * → [{id: 4093, resource_id: 12}].
     */
    public static Future<JsonArray> blockingBookings(EventBus eb, JsonArray resourceIds, String startAt, String endAt) {
        Promise<JsonArray> promise = Promise.promise();
        if (eb == null || resourceIds == null || resourceIds.isEmpty()) {
            promise.complete(new JsonArray());
            return promise.future();
        }
        JsonObject msg = new JsonObject()
                .put("action",      "busy-resources")
                .put("resourceIds", resourceIds)
                .put("startAt",     startAt)
                .put("endAt",       endAt);
        eb.request(RBS_BUS, msg, (AsyncResult<Message<Object>> reply) -> {
            if (reply.failed()) {
                log.error("[EDT@RbsBridgeService] RBS busy-resources error: " + reply.cause().getMessage());
                promise.fail(reply.cause());
                return;
            }
            promise.complete(extractCreatedBookings((JsonObject) reply.result().body()));
        });
        return promise.future();
    }

    /**
     * Ressources occupées sur un créneau : réservées (hors réservations du cours lui-même) ou
     * portées par un autre cours de l'emploi du temps sous le même nom de salle.
     * Ex. ressources {12: "Salle 201", 15: "Salle 105"}, réservation 4093 sur 12, cours voisin en
     * « Salle 105 » → [12, 15] ; si 4093 est la réservation du cours modifié → [15].
     *
     * @param resources     ressources RBS de l'établissement [{id, name}]
     * @param bookings      réservations bloquantes [{id, resource_id}]
     * @param ownBookingIds réservations du cours modifié (ne comptent pas)
     * @param roomLabels    noms de salle des autres cours qui chevauchent le créneau
     */
    public static JsonArray busyResourceIds(JsonArray resources, JsonArray bookings, JsonArray ownBookingIds, List<String> roomLabels) {
        Set<Integer> busy = new LinkedHashSet<>();
        for (Object o : bookings) {
            JsonObject b = (JsonObject) o;
            if (!ownBookingIds.contains(b.getInteger("id")) && b.getInteger("resource_id") != null) busy.add(b.getInteger("resource_id"));
        }
        for (Object o : resources) {
            JsonObject r = (JsonObject) o;
            String name = r.getString("name", "").trim();
            if (!name.isEmpty() && roomLabels.stream().anyMatch(label -> name.equalsIgnoreCase(label.trim()))) busy.add(r.getInteger("id"));
        }
        return new JsonArray(new ArrayList<>(busy));
    }

    /**
     * Réservations posées par l'import des salles de l'emploi du temps dans RBS (une réservation
     * périodique par créneau hebdomadaire, ex. « Amphithéâtre4 — vendredi 08:00-09:00 ») qui
     * correspondent à ce cours sans lui être rattachées : salle du même nom (sans casse ni
     * espaces) et mêmes début et fin exacts que le cours enregistré.
     * Ex. cours 401 du 16/10 08:00-09:00 en « Amphithéâtre4 » + occurrence 3467 du même créneau → [3467].
     *
     * @param course    cours enregistré (startDate, endDate, roomLabels)
     * @param resources ressources RBS de l'établissement [{id, name}]
     * @param bookings  réservations bloquantes [{id, resource_id, start_local, end_local}]
     */
    public static JsonArray importedOwnBookings(JsonObject course, JsonArray resources, JsonArray bookings) {
        List<String> labels = new ArrayList<>();
        array(course, "roomLabels").forEach(l -> { if (l != null && !String.valueOf(l).trim().isEmpty()) labels.add(String.valueOf(l).trim().toLowerCase()); });
        String start = localDateTime(course.getString(Field.STARTDATE));
        String end = localDateTime(course.getString(Field.ENDDATE));
        JsonArray ids = new JsonArray();
        if (labels.isEmpty() || start == null || end == null) return ids;
        Set<Integer> rooms = new LinkedHashSet<>();
        for (Object o : resources) {
            JsonObject r = (JsonObject) o;
            if (labels.contains(r.getString("name", "").trim().toLowerCase())) rooms.add(r.getInteger("id"));
        }
        for (Object o : bookings) {
            JsonObject b = (JsonObject) o;
            if (rooms.contains(b.getInteger("resource_id")) && start.equals(b.getString("start_local")) && end.equals(b.getString("end_local"))) ids.add(b.getInteger("id"));
        }
        return ids;
    }

    /**
     * Tableau `key` de `o`, vide s'il est absent ou à null : `getJsonArray(key, défaut)` renvoie
     * null, et non le défaut, quand la clé existe avec la valeur null.
     * Ex. cours importé {"rbsBookingIds": null} → [].
     */
    static JsonArray array(JsonObject o, String key) {
        JsonArray a = o == null ? null : o.getJsonArray(key);
        return a == null ? new JsonArray() : a;
    }

    /** « 2026-10-16 08:00:00 » ou « 2026-10-16T08:00:00.000 » → « 2026-10-16T08:00:00 ». */
    private static String localDateTime(String value) {
        if (value == null || value.length() < 19) return null;
        return value.substring(0, 19).replace(' ', 'T');
    }

    /**
     * Toutes les réservations d'un cours : celles qui lui sont rattachées (rbsBookingIds) et celles
     * posées par l'import des salles qui lui correspondent (cf. importedOwnBookings). Ce sont elles
     * qui ne le rendent pas « occupé », qu'on remplace à la modification et qu'on libère à la
     * suppression. Ex. cours importé sans rbsBookingIds en « Amphithéâtre4 » → [3467].
     */
    public static Future<JsonArray> ownBookingIds(EventBus eb, JsonObject course) {
        try {
            return ownBookingIdsOf(eb, course);
        } catch (RuntimeException e) {
            // Jamais d'exception vers l'appelant : elle l'empêcherait de répondre à la requête
            // (suppression de cours restée sans réponse, vu en prod le 17/12/2026).
            log.error("[RbsBridgeService::ownBookingIds] cours " + course.getString("_id"), e);
            return Future.failedFuture(e);
        }
    }

    private static Future<JsonArray> ownBookingIdsOf(EventBus eb, JsonObject course) {
        JsonArray linked = array(course, Field.RBS_BOOKING_IDS).copy();
        String start = localDateTime(course.getString(Field.STARTDATE));
        String end = localDateTime(course.getString(Field.ENDDATE));
        if (array(course, "roomLabels").isEmpty() || start == null || end == null
                || course.getString("structureId") == null) {
            return Future.succeededFuture(linked);
        }
        return listResourcesForStructure(eb, course.getString("structureId")).compose(list -> {
            JsonArray resources = array(list, "resources");
            // Seules les ressources portant le nom d'une salle du cours sont interrogées.
            List<String> labels = new ArrayList<>();
            array(course, "roomLabels").forEach(l -> { if (l != null) labels.add(String.valueOf(l).trim().toLowerCase()); });
            JsonArray ids = new JsonArray();
            resources.forEach(r -> { if (labels.contains(((JsonObject) r).getString("name", "").trim().toLowerCase())) ids.add(((JsonObject) r).getInteger("id")); });
            if (ids.isEmpty()) return Future.succeededFuture(linked);
            return blockingBookings(eb, ids, start, end).map(bookings -> {
                for (Object id : importedOwnBookings(course, resources, bookings)) if (!linked.contains(id)) linked.add(id);
                return linked;
            });
        }).recover(err -> Future.succeededFuture(linked));
    }

    private static JsonArray extractCreatedBookings(JsonObject busReply) {
        // BusResponseHandler.busArrayHandler enveloppe la réponse dans {status:"ok", result:[...]}
        if (busReply == null || !"ok".equals(busReply.getString("status"))) return new JsonArray();
        JsonArray result = busReply.getJsonArray("result");
        return result != null ? result : new JsonArray();
    }
}
