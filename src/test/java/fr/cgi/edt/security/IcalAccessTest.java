package fr.cgi.edt.security;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.entcore.common.user.UserInfos;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IcalAccessTest {

    private static final String COLLEGE = "college-a";

    private UserInfos user(String id, String... structures) {
        final UserInfos u = new UserInfos();
        u.setUserId(id);
        u.setStructures(Arrays.asList(structures));
        return u;
    }

    /** Un parent dont l'enfant « eleve-1 » est scolarisé au collège A. */
    private IcalAccess avecEnfant() {
        final JsonArray children = new JsonArray().add(new JsonObject().put("id", "eleve-1")
                .put("structures", new JsonArray().add(new JsonObject().put("id", COLLEGE))));
        return new IcalAccess(u -> Future.succeededFuture(children));
    }

    private IcalAccess sansEnfant() {
        return new IcalAccess(u -> Future.succeededFuture(new JsonArray()));
    }

    @Test
    void soiMemeAutorise() {
        assertTrue(sansEnfant().authorize(user("eleve-1", COLLEGE), COLLEGE, null).result());
        assertTrue(sansEnfant().authorize(user("eleve-1", COLLEGE), COLLEGE, "eleve-1").result());
    }

    @Test
    void eleveNePeutPasExporterUnAutreEleve() {
        assertFalse(sansEnfant().authorize(user("eleve-1", COLLEGE), COLLEGE, "eleve-2").result());
    }

    @Test
    void parentExporteSonEnfant() {
        assertTrue(avecEnfant().authorize(user("parent-1", COLLEGE), COLLEGE, "eleve-1").result());
    }

    @Test
    void parentNePeutPasExporterUnEleveQuiNestPasSonEnfant() {
        assertFalse(avecEnfant().authorize(user("parent-1", COLLEGE), COLLEGE, "eleve-9").result());
    }

    @Test
    void etablissementEtranger() {
        assertFalse(sansEnfant().authorize(user("eleve-1", COLLEGE), "lycee-b", null).result());
        assertFalse(avecEnfant().authorize(user("parent-1", COLLEGE), "lycee-b", "eleve-1").result());
        assertFalse(sansEnfant().authorize(user("eleve-1", COLLEGE), "", null).result());
    }

    @Test
    void echecDeLectureDesEnfantsRefuse() {
        final IcalAccess access = new IcalAccess(u -> Future.failedFuture("neo4j hors service"));
        assertFalse(access.authorize(user("parent-1", COLLEGE), COLLEGE, "eleve-1").result());
    }
}
