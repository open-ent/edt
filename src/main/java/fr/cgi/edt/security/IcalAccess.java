package fr.cgi.edt.security;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.entcore.common.user.UserInfos;

import java.util.function.Function;

/**
 * Règle d'accès à l'export de l'emploi du temps (route {@code GET /edt/ical}) : chacun exporte
 * le sien, un parent exporte celui de l'un de ses enfants, personne d'autre.
 *
 * Ex. l'élève A demande {@code studentId=<élève B>} → refusé (403). Le parent de A demande
 * {@code studentId=<A>} pour un établissement de A → autorisé.
 * Le contrôle porte aussi sur l'établissement : on n'exporte que dans un établissement de la
 * personne concernée.
 */
public class IcalAccess {

    /** Renvoie les enfants d'un usager (JSON : id, structures[{id}]), vide si aucun. */
    private final Function<UserInfos, Future<JsonArray>> childrenOf;

    public IcalAccess(Function<UserInfos, Future<JsonArray>> childrenOf) {
        this.childrenOf = childrenOf;
    }

    /**
     * @param studentId usager dont on exporte l'emploi du temps ; vide = soi-même
     * @return vrai si l'export est autorisé
     */
    public Future<Boolean> authorize(UserInfos user, String structureId, String studentId) {
        if (user == null || structureId == null || structureId.isEmpty()) return Future.succeededFuture(false);
        final boolean self = studentId == null || studentId.isEmpty() || studentId.equals(user.getUserId());
        if (self) {
            final boolean inStructure = user.getStructures() != null && user.getStructures().contains(structureId);
            return Future.succeededFuture(inStructure || user.isADMC());
        }
        return childrenOf.apply(user).map(children -> {
            for (int i = 0; i < children.size(); i++) {
                final JsonObject child = children.getJsonObject(i);
                if (!studentId.equals(child.getString("id"))) continue;
                final JsonArray structures = child.getJsonArray("structures", new JsonArray());
                for (int j = 0; j < structures.size(); j++) {
                    final Object s = structures.getValue(j);
                    final String id = s instanceof JsonObject ? ((JsonObject) s).getString("id") : String.valueOf(s);
                    if (structureId.equals(id)) return true;
                }
            }
            return false;
        }).recover(err -> Future.succeededFuture(false));
    }
}
