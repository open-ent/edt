package fr.cgi.edt.security;

import fr.cgi.edt.utils.EdtWorkflowActions;
import fr.wseduc.webutils.http.Binding;
import io.vertx.core.Handler;
import io.vertx.core.http.HttpServerRequest;
import org.entcore.common.http.filter.ResourcesProvider;
import org.entcore.common.user.DefaultFunctions;
import org.entcore.common.user.UserInfos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Étiquettes de cours : il faut le droit de gérer les cours, dans l'établissement demandé.
 * Exemple : un gestionnaire du collège A ne crée ni ne supprime d'étiquette au lycée B.
 */
public class ManageCourseTag implements ResourcesProvider {

    @Override
    public void authorize(HttpServerRequest request, Binding binding, UserInfos user, Handler<Boolean> handler) {
        final List<String> structures = structures(user);
        if (structures == null) {
            handler.handle(true);
            return;
        }
        final String structureId = request.getParam("structureId");
        handler.handle(new WorkflowActionUtils().hasRight(user, EdtWorkflowActions.MANAGE.toString())
                && !structures.isEmpty()
                && (structureId == null || structures.contains(structureId)));
    }

    /** Établissements de l'usager, périmètre d'administrateur local compris ; null = tous (administrateur central). */
    public static List<String> structures(UserInfos user) {
        if (user == null) {
            return Collections.emptyList();
        }
        if (user.isADMC()) {
            return null;
        }
        final List<String> structures = new ArrayList<>();
        if (user.getStructures() != null) {
            structures.addAll(user.getStructures());
        }
        final UserInfos.Function local = user.getFunctions() == null ? null : user.getFunctions().get(DefaultFunctions.ADMIN_LOCAL);
        if (local != null && local.getScope() != null) {
            structures.addAll(local.getScope());
        }
        return structures;
    }
}
