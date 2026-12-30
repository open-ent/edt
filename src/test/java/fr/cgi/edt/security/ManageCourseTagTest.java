package fr.cgi.edt.security;

import io.vertx.core.http.HttpServerRequest;
import org.entcore.common.user.DefaultFunctions;
import org.entcore.common.user.UserInfos;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManageCourseTagTest {

    private Boolean authorize(String structureId, UserInfos user) {
        final HttpServerRequest request = mock(HttpServerRequest.class);
        when(request.getParam("structureId")).thenReturn(structureId);
        final AtomicReference<Boolean> result = new AtomicReference<>();
        new ManageCourseTag().authorize(request, null, user, result::set);
        return result.get();
    }

    private UserInfos user(boolean gestion, String... structures) {
        final UserInfos user = new UserInfos();
        user.setStructures(Arrays.asList(structures));
        final List<UserInfos.Action> actions = new ArrayList<>();
        if (gestion) {
            final UserInfos.Action action = new UserInfos.Action();
            action.setDisplayName("edt.manage");
            actions.add(action);
        }
        user.setAuthorizedActions(actions);
        user.setFunctions(new HashMap<>());
        return user;
    }

    private UserInfos avec(UserInfos user, String fonction, String... perimetre) {
        final UserInfos.Function function = new UserInfos.Function();
        function.setScope(Arrays.asList(perimetre));
        user.getFunctions().put(fonction, function);
        return user;
    }

    @Test
    void familleRefusee() {
        assertEquals(false, authorize("college-a", user(false, "college-a")));
    }

    @Test
    void gestionnaireLimiteASonEtablissement() {
        assertEquals(true, authorize("college-a", user(true, "college-a")));
        assertEquals(false, authorize("lycee-b", user(true, "college-a")));
    }

    @Test
    void administrateurLocalDansSonPerimetre() {
        assertEquals(true, authorize("lycee-b", avec(user(true, "college-a"), DefaultFunctions.ADMIN_LOCAL, "lycee-b")));
        assertEquals(false, authorize("lycee-c", avec(user(true, "college-a"), DefaultFunctions.ADMIN_LOCAL, "lycee-b")));
    }

    @Test
    void administrateurCentralPartout() {
        assertEquals(true, authorize("lycee-b", avec(user(false), DefaultFunctions.SUPER_ADMIN)));
    }

    @Test
    void sansEtablissementDansLAdresse() {
        assertEquals(true, authorize(null, user(true, "college-a")));
        assertEquals(false, authorize(null, user(false, "college-a")));
        assertEquals(false, authorize(null, user(true)));
    }
}
