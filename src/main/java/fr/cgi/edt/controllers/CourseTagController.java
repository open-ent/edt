package fr.cgi.edt.controllers;

import fr.cgi.edt.core.constants.Field;
import fr.cgi.edt.helper.CourseTagHelper;
import fr.cgi.edt.security.ManageCourseTag;
import fr.cgi.edt.services.CourseTagService;
import fr.cgi.edt.services.impl.DefaultCourseTagService;
import fr.wseduc.rs.*;
import fr.wseduc.security.ActionType;
import fr.wseduc.security.SecuredAction;
import fr.wseduc.webutils.request.RequestUtils;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.entcore.common.controller.ControllerHelper;
import org.entcore.common.http.filter.ResourceFilter;
import org.entcore.common.user.UserUtils;

public class CourseTagController extends ControllerHelper {

    private final CourseTagService courseTagService;

    public CourseTagController(CourseTagService courseTagService) {
        this.courseTagService = courseTagService;
    }

    @Get("/structures/:structureId/course/tags")
    @ApiDoc("Get course tags")
    @ResourceFilter(ManageCourseTag.class)
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    public void getCourseTags(final HttpServerRequest request) {
        String structureId = request.getParam(Field.STRUCTUREID);

        courseTagService.getCourseTags(structureId)
                .onSuccess(result -> renderJson(request, new JsonArray(result)))
                .onFailure(err -> badRequest(request));

    }

    @Post("/structures/:structureId/course/tag")
    @ResourceFilter(ManageCourseTag.class)
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    public void createCourseTag(final HttpServerRequest request) {
        RequestUtils.bodyToJson(request, pathPrefix + "courseTag", courseTag -> {
            String structureId = request.getParam(Field.STRUCTUREID);

            courseTagService.createCourseTag(structureId, courseTag)
                    .onSuccess(result -> renderJson(request, result))
                    .onFailure(err -> badRequest(request));
        });
    }

    @Delete("/structures/:structureId/course/tag/:id")
    @ResourceFilter(ManageCourseTag.class)
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    public void deleteCourseTag(final HttpServerRequest request) {

        String structureId = request.getParam(Field.STRUCTUREID);
        Integer courseTagId = Integer.parseInt(request.getParam(Field.ID));

        courseTagService.deleteCourseTag(structureId, courseTagId)
                .onSuccess(result -> renderTag(request, result))
                .onFailure(err -> badRequest(request));
    }

    @Put("/course/tag")
    @ResourceFilter(ManageCourseTag.class)
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    public void updateCourseTag(final HttpServerRequest request) {

        // L'adresse ne porte pas l'établissement : c'est la requête SQL qui limite aux établissements de l'usager.
        // Exemple : un gestionnaire du collège A qui envoie le numéro d'une étiquette du lycée B reçoit « non trouvé ».
        UserUtils.getUserInfos(eb, request, user -> RequestUtils.bodyToJson(request, pathPrefix + "courseTag", courseTag ->
                courseTagService.updateCourseTag(courseTag, ManageCourseTag.structures(user))
                        .onSuccess(result -> renderTag(request, result))
                        .onFailure(err -> badRequest(request))));
    }

    @Put("/structures/:structureId/course/tag/:id/hidden")
    @ResourceFilter(ManageCourseTag.class)
    @SecuredAction(value = "", type = ActionType.RESOURCE)
    public void updateCourseTagHidden(final HttpServerRequest request) {

        String structureId = request.getParam(Field.STRUCTUREID);
        Integer courseTagId = Integer.parseInt(request.getParam(Field.ID));

        RequestUtils.bodyToJson(request, body -> courseTagService.updateCourseTagHidden(structureId,
                        courseTagId, body.getBoolean(Field.ISHIDDEN, false))
                .onSuccess(result -> {
                    if (result != null && result.containsKey(Field.ID)) {
                        renderJson(request, result);
                    } else {
                        notFound(request, "course.tag.not.found.in.structure");
                    }
                })
                .onFailure(err -> badRequest(request)));
    }

    /** Rend l'étiquette touchée, ou « non trouvé » si aucune ne correspond dans l'établissement. */
    private void renderTag(HttpServerRequest request, JsonObject result) {
        if (result == null || result.isEmpty()) {
            notFound(request, "course.tag.not.found.in.structure");
        } else {
            renderJson(request, result);
        }
    }
}
