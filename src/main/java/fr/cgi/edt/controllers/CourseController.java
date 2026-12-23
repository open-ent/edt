package fr.cgi.edt.controllers;


import fr.cgi.edt.ical.IcalSerializer;
import fr.cgi.edt.security.EdtAccessIfMyStructure;
import fr.cgi.edt.security.IcalAccess;
import fr.cgi.edt.services.UserService;
import fr.cgi.edt.services.impl.UserServiceNeo4jImpl;
import org.entcore.common.user.UserInfos;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import fr.cgi.edt.utils.DateHelper;
import java.util.List;
import java.util.ArrayList;
import fr.wseduc.mongodb.MongoDb;
import fr.cgi.edt.services.impl.RbsBridgeService;
import fr.cgi.edt.Edt;
import fr.cgi.edt.services.CourseService;
import fr.cgi.edt.services.impl.DefaultCourseService;
import fr.wseduc.rs.*;
import fr.wseduc.security.ActionType;
import fr.wseduc.security.SecuredAction;
import fr.wseduc.webutils.request.RequestUtils;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.EventBus;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.entcore.common.controller.ControllerHelper;
import org.entcore.common.http.filter.ResourceFilter;
import org.entcore.common.user.UserUtils;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Vert.x backend controller for the application using Mongodb.
 */
public class CourseController extends ControllerHelper {

    private final CourseService courseService;
    private final UserService userService;
    private final IcalAccess icalAccess;
    /** Plage maximale d'un export : évite d'exporter des années entières d'un coup. */
    static final long ICAL_MAX_DAYS = 366;

    public CourseController(EventBus eb, CourseService courseService) {
        this(eb, courseService, new UserServiceNeo4jImpl());
    }

    CourseController(EventBus eb, CourseService courseService, UserService userService) {
        this.courseService = courseService;
        this.userService = userService;
        this.icalAccess = new IcalAccess(user -> {
            final Promise<JsonArray> promise = Promise.promise();
            userService.getChildrenInformation(user, result -> {
                if (result.isRight()) promise.complete(result.right().getValue());
                else promise.fail(result.left().getValue());
            });
            return promise.future();
        });
    }

    /**
     * Exporte l'emploi du temps au format iCalendar (.ics) pour un agenda externe.
     * Paramètres : structureId, start et end (AAAA-MM-JJ, au plus 366 jours), studentId facultatif
     * (un enfant, pour un parent). Ex. {@code /edt/ical?structureId=abc&start=2025-09-01&end=2025-09-07}.
     * Réponses : 200 fichier ; 400 paramètres invalides ; 403 emploi du temps d'une autre personne.
     */
    @Get("/ical")
    @ApiDoc("Export iCalendar (.ics) de son emploi du temps, ou de celui d'un de ses enfants.")
    @SecuredAction(value = "", type = ActionType.AUTHENTICATED)
    public void exportIcal(final HttpServerRequest request) {
        final String structureId = request.getParam("structureId");
        final String studentId = request.getParam("studentId");
        final LocalDate start = parseDay(request.getParam("start"));
        final LocalDate end = parseDay(request.getParam("end"));
        if (structureId == null || structureId.isEmpty() || start == null || end == null || end.isBefore(start)
                || ChronoUnit.DAYS.between(start, end) > ICAL_MAX_DAYS) {
            badRequest(request);
            return;
        }
        UserUtils.getUserInfos(eb, request, user -> {
            if (user == null) {
                unauthorized(request);
                return;
            }
            icalAccess.authorize(user, structureId, studentId).onSuccess(allowed -> {
                if (!allowed) {
                    forbidden(request);
                    return;
                }
                final boolean self = studentId == null || studentId.isEmpty() || studentId.equals(user.getUserId());
                final boolean teaching = self && ("Teacher".equals(user.getType()) || "Personnel".equals(user.getType()));
                if (teaching) {
                    readAndSend(request, user, structureId, start, end,
                            new JsonArray().add(user.getUserId()), new JsonArray(), new JsonArray(), new JsonArray());
                    return;
                }
                userService.getAudience(self ? user.getUserId() : studentId, audience -> {
                    if (audience.isLeft()) {
                        renderError(request);
                        return;
                    }
                    final JsonObject a = audience.right().getValue();
                    readAndSend(request, user, structureId, start, end, new JsonArray(),
                            a.getJsonArray("groupIds"), a.getJsonArray("groupExternalIds"), a.getJsonArray("groupNames"));
                });
            }).onFailure(err -> forbidden(request));
        });
    }

    private void readAndSend(HttpServerRequest request, UserInfos user, String structureId, LocalDate start, LocalDate end,
                             JsonArray teacherIds, JsonArray groupIds, JsonArray groupExternalIds, JsonArray groupNames) {
        if (teacherIds.isEmpty() && groupIds.isEmpty()) {
            // Aucun rattachement : fichier valide sans événement plutôt qu'une lecture non filtrée.
            sendIcal(request, new JsonArray());
            return;
        }
        courseService.getCourses(structureId, start.toString(), end.toString(), teacherIds, groupIds, groupExternalIds,
                        groupNames, null, null, null, null, user)
                .onSuccess(courses -> sendIcal(request, courses))
                .onFailure(err -> renderError(request));
    }

    private void sendIcal(HttpServerRequest request, JsonArray courses) {
        request.response()
                .putHeader("Content-Type", "text/calendar; charset=utf-8")
                .putHeader("Content-Disposition", "attachment; filename=emploi-du-temps.ics")
                .end(IcalSerializer.serialize(courses, Instant.now()));
    }

    private static LocalDate parseDay(String value) {
        try {
            return value == null ? null : LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    @Post("/structures/:structureId/common/courses/:startAt/:endAt")
    @ApiDoc("get courses")
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    @ResourceFilter(EdtAccessIfMyStructure.class)
    public void getCourses(final HttpServerRequest request) {
        RequestUtils.bodyToJson(request, event -> {
            final String structureId = request.getParam("structureId");
            final String startAt = request.getParam("startAt");
            final String endAt = request.getParam("endAt");
            final JsonArray teacherIds = event.getJsonArray("teacherIds");
            final JsonArray groupIds = event.getJsonArray("groupIds");
            final JsonArray groupExternalIds = new JsonArray(event.getJsonArray("groupExternalIds").stream()
                    .filter(Objects::nonNull).collect(Collectors.toList()));
            final JsonArray groupNames = event.getJsonArray("groupNames");
            final String startTime = event.getString("startTime");
            final String endTime = event.getString("endTime");
            final Boolean union = event.getBoolean("union");
            final Boolean crossDateFilter = event.getBoolean("crossDateFilter");

            UserUtils.getUserInfos(eb, request, user -> courseService.getCourses(structureId, startAt, endAt, teacherIds, groupIds, groupExternalIds, groupNames,
                            startTime, endTime, union, crossDateFilter, user)
                    .onSuccess(result -> renderJson(request, result))
                    .onFailure(err -> badRequest(request)));
        });
    }

    // Pas de filtre par salle natif côté EDT (Mongo) : on récupère tous les cours de la
    // structure sur la période (filtres enseignant/groupe vides -> aucune restriction, cf.
    // DefaultCommonCoursService#listCoursesBetweenTwoDates) puis on filtre ici par roomLabels.
    // Consommé par RBS pour avertir d'un conflit avec l'emploi du temps avant une réservation.
    @Get("/structures/:structureId/room-conflicts/:startAt/:endAt")
    @ApiDoc("Cours EDT existants dans une salle donnée sur une période (détection de conflit avant une réservation RBS).")
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    @ResourceFilter(EdtAccessIfMyStructure.class)
    public void getRoomConflicts(final HttpServerRequest request) {
        final String structureId = request.getParam("structureId");
        final String startAt = request.getParam("startAt");
        final String endAt = request.getParam("endAt");
        final String room = request.params().get("room");

        if (room == null || room.trim().isEmpty()) {
            renderJson(request, new JsonArray());
            return;
        }

        // L'appel interne (bus vie-scolaire, EventBusController#courseBusService) exige un format
        // strict YYYY-MM-DD — startAt/endAt reçus ici sont des datetimes ISO complets (le créneau
        // horaire précis de la réservation), on ne garde que la date pour cet appel et on filtre
        // le chevauchement horaire nous-mêmes ci-dessous.
        final String startDateOnly = startAt.length() >= 10 ? startAt.substring(0, 10) : startAt;
        final String endDateOnly = endAt.length() >= 10 ? endAt.substring(0, 10) : endAt;
        final Date requestedStart = parseIsoDateTime(startAt);
        final Date requestedEnd = parseIsoDateTime(endAt);

        courseService.getCourses(structureId, startDateOnly, endDateOnly, new JsonArray(), new JsonArray(), new JsonArray(),
                        new JsonArray(), null, null, true, false, null)
                .onSuccess(courses -> {
                    JsonArray matching = new JsonArray();
                    for (Object o : courses) {
                        JsonObject course = (JsonObject) o;
                        JsonArray roomLabels = course.getJsonArray("roomLabels", new JsonArray());
                        boolean matchesRoom = roomLabels.stream()
                                .anyMatch(r -> room.trim().equalsIgnoreCase(String.valueOf(r).trim()));
                        if (matchesRoom && overlaps(course, requestedStart, requestedEnd)) {
                            matching.add(course);
                        }
                    }
                    renderJson(request, matching);
                })
                .onFailure(err -> badRequest(request));
    }

    @Get("/structures/:structureId/rbs/availability/:startAt/:endAt")
    @ApiDoc("Ressources RBS occupées sur un créneau (réservations et autres cours), pour bloquer une salle prise et proposer les libres. ?course=<id> : cours modifié, dont les propres réservations ne comptent pas.")
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    @ResourceFilter(EdtAccessIfMyStructure.class)
    public void getRbsAvailability(final HttpServerRequest request) {
        final String startAt = request.getParam("startAt");
        final String endAt = request.getParam("endAt");
        if (parseIsoDateTime(startAt) == null || parseIsoDateTime(endAt) == null) {
            badRequest(request);
            return;
        }
        List<String[]> slots = new ArrayList<>();
        slots.add(new String[]{startAt, endAt});
        rbsAvailability(request.getParam("structureId"), request.params().get("course"), null, slots)
                .onSuccess(result -> renderJson(request, result))
                .onFailure(err -> renderError(request));
    }

    @Post("/structures/:structureId/rbs/availability")
    @ApiDoc("Comme GET …/rbs/availability, pour plusieurs créneaux d'un coup (série de cours) : {slots:[{startAt,endAt}], course?, recurrence?} → {busy:[ids], dates:{id:[jours]}}. recurrence : série modifiée, dont les occurrences à venir et leurs réservations ne comptent pas.")
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    @ResourceFilter(EdtAccessIfMyStructure.class)
    public void postRbsAvailability(final HttpServerRequest request) {
        RequestUtils.bodyToJson(request, body -> {
            JsonArray raw = body.getJsonArray("slots", new JsonArray());
            List<String[]> slots = new ArrayList<>();
            for (Object o : raw) {
                if (!(o instanceof JsonObject)) continue;
                String start = ((JsonObject) o).getString("startAt"), end = ((JsonObject) o).getString("endAt");
                if (parseIsoDateTime(start) != null && parseIsoDateTime(end) != null) slots.add(new String[]{start, end});
            }
            // Une série couvre au plus une année scolaire : quelques centaines de créneaux.
            if (slots.isEmpty() || slots.size() > MAX_AVAILABILITY_SLOTS) {
                badRequest(request);
                return;
            }
            rbsAvailability(request.getParam("structureId"), body.getString("course"), body.getString("recurrence"), slots)
                    .onSuccess(result -> renderJson(request, result))
                    .onFailure(err -> renderError(request));
        });
    }

    private static final int MAX_AVAILABILITY_SLOTS = 500;

    /** Occurrences à venir d'une série (même filtre qu'EdtServiceMongoImpl.matcherFutureRecurrence). */
    private Future<JsonArray> futureRecurrence(String recurrence) {
        Promise<JsonArray> promise = Promise.promise();
        JsonObject matcher = new JsonObject().put("recurrence", recurrence)
                .put("startDate", new JsonObject().put("$gt", new DateHelper().now()));
        MongoDb.getInstance().find(Edt.EDT_COLLECTION, matcher, msg -> promise.complete(
                "ok".equals(msg.body().getString("status")) ? msg.body().getJsonArray("results", new JsonArray()) : new JsonArray()));
        return promise.future();
    }

    /**
     * Ressources RBS occupées sur des créneaux (heure de Paris) : réservées (hors réservations du
     * cours modifié, rattachées ou posées par l'import des salles) ou portées par un autre cours
     * sous le même nom de salle. Les cours de l'établissement sont lus une fois sur toute la
     * période. Ex. lundis 12/10 et 19/10 08:00-09:00, salle 12 prise le 19 →
     * {busy: [12], dates: {"12": ["2026-10-19"]}}.
     */
    private Future<JsonObject> rbsAvailability(String structureId, String courseId, String recurrence, List<String[]> slots) {
        Promise<JsonArray> ownBookings = Promise.promise();
        if (recurrence != null && !recurrence.isEmpty()) {
            // Série modifiée : les réservations de toutes ses occurrences à venir sont les siennes.
            futureRecurrence(recurrence).compose(occurrences -> {
                List<Future<JsonArray>> owned = new ArrayList<>();
                occurrences.forEach(c -> owned.add(RbsBridgeService.ownBookingIds(eb, (JsonObject) c)));
                return Future.all(owned).otherwiseEmpty().map(v -> {
                    JsonArray ids = new JsonArray();
                    owned.forEach(f -> { if (f.succeeded()) f.result().forEach(b -> { if (!ids.contains(b)) ids.add(b); }); });
                    return ids;
                });
            }).onComplete(ar -> ownBookings.complete(ar.succeeded() ? ar.result() : new JsonArray()));
        } else if (courseId == null || courseId.isEmpty()) ownBookings.complete(new JsonArray());
        else MongoDb.getInstance().findOne(Edt.EDT_COLLECTION, new JsonObject().put("_id", courseId), msg -> {
            JsonObject course = "ok".equals(msg.body().getString("status")) ? msg.body().getJsonObject("result") : null;
            if (course == null) ownBookings.complete(new JsonArray());
            else RbsBridgeService.ownBookingIds(eb, course).onComplete(ar -> ownBookings.complete(ar.succeeded() ? ar.result() : new JsonArray()));
        });

        String firstDay = slots.stream().map(s -> s[0].substring(0, 10)).min(String::compareTo).orElse("");
        String lastDay = slots.stream().map(s -> s[1].substring(0, 10)).max(String::compareTo).orElse("");
        return RbsBridgeService.listResourcesForStructure(eb, structureId).compose(list -> {
            JsonArray resources = list.getJsonArray("resources", new JsonArray());
            JsonArray ids = new JsonArray();
            resources.forEach(r -> ids.add(((JsonObject) r).getInteger("id")));
            List<Future<JsonArray>> bookings = new ArrayList<>();
            for (String[] slot : slots) bookings.add(RbsBridgeService.blockingBookings(eb, ids, slot[0], slot[1]));
            Future<JsonArray> courses = courseService.getCourses(structureId, firstDay, lastDay,
                    new JsonArray(), new JsonArray(), new JsonArray(), new JsonArray(), null, null, true, false, null);
            return Future.all(Future.all(bookings), courses, ownBookings.future()).map(all -> {
                JsonArray busy = new JsonArray();
                JsonObject dates = new JsonObject();
                for (int i = 0; i < slots.size(); i++) {
                    Date start = parseIsoDateTime(slots.get(i)[0]), end = parseIsoDateTime(slots.get(i)[1]);
                    List<String> labels = new ArrayList<>();
                    for (Object o : courses.result()) {
                        JsonObject c = (JsonObject) o;
                        if (Objects.equals(c.getString("_id"), courseId) || (recurrence != null && recurrence.equals(c.getString("recurrence"))) || !overlaps(c, start, end)) continue;
                        c.getJsonArray("roomLabels", new JsonArray()).forEach(l -> { if (l != null) labels.add(String.valueOf(l)); });
                    }
                    String day = slots.get(i)[0].substring(0, 10);
                    for (Object id : RbsBridgeService.busyResourceIds(resources, bookings.get(i).result(), ownBookings.future().result(), labels)) {
                        if (!busy.contains(id)) busy.add(id);
                        JsonArray days = dates.getJsonArray(String.valueOf(id), new JsonArray());
                        if (!days.contains(day)) days.add(day);
                        dates.put(String.valueOf(id), days);
                    }
                }
                return new JsonObject().put("busy", busy).put("dates", dates);
            });
        });
    }

    private static Date parseIsoDateTime(String value) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss").parse(value);
        } catch (ParseException e) {
            return null;
        }
    }

    private static Date parseCourseDate(String value) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").parse(value);
        } catch (ParseException | NullPointerException e) {
            return null;
        }
    }

    private static boolean overlaps(JsonObject course, Date requestedStart, Date requestedEnd) {
        if (requestedStart == null || requestedEnd == null) {
            return true; // dates non fournies/invalides : on ne filtre pas, on garde tout (comportement précédent)
        }
        Date courseStart = parseCourseDate(course.getString("startDate"));
        Date courseEnd = parseCourseDate(course.getString("endDate"));
        if (courseStart == null || courseEnd == null) {
            return true;
        }
        return courseStart.before(requestedEnd) && courseEnd.after(requestedStart);
    }
}
