package fr.cgi.edt.services;

import fr.wseduc.webutils.Either;
import org.entcore.common.user.UserInfos;
import io.vertx.core.Handler;
import io.vertx.core.json.JsonArray;

public interface UserService {
	/**
	 * Returns user children information
	 * @param user current
	 * @param handler handler returning data
	 */
    void getChildrenInformation(UserInfos user, Handler<Either<String, JsonArray>> handler);

    /**
     * Classes et groupes d'un élève, pour retrouver ses cours.
     * Ex. { "groupIds": ["c401", "g-latin"], "groupExternalIds": ["707249$401"], "groupNames": ["401", "Latin"] }
     * @param userId identifiant de l'élève
     * @param handler handler returning data
     */
    void getAudience(String userId, Handler<Either<String, io.vertx.core.json.JsonObject>> handler);
}
