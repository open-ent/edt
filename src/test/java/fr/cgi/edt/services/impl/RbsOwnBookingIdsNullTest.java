package fr.cgi.edt.services.impl;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cours aux tableaux à null (rbsBookingIds, roomLabels), comme les blocs récurrents importés :
 * ownBookingIds répond sans exception, sinon la suppression du cours reste sans réponse.
 */
class RbsOwnBookingIdsNullTest {

    private static JsonObject blocImporte() {
        return new JsonObject().put("_id", "7befec68").put("structureId", "90836eba")
                .put("startDate", "2027-01-04 08:00:00").put("endDate", "2027-01-04 12:00:00")
                .putNull("rbsBookingIds").putNull("roomLabels");
    }

    @Test
    void tableauxANullLusCommeVides() {
        assertEquals(new JsonArray(), RbsBridgeService.array(blocImporte(), "rbsBookingIds"));
        assertEquals(new JsonArray(), RbsBridgeService.array(blocImporte(), "absent"));
        assertEquals(new JsonArray(), RbsBridgeService.array(null, "roomLabels"));
    }

    @Test
    void coursSansReservationNiSalle() {
        // Sans salle, aucune requête au bus : le bus peut être absent.
        Future<JsonArray> ids = RbsBridgeService.ownBookingIds(null, blocImporte());
        assertTrue(ids.succeeded());
        assertEquals(new JsonArray(), ids.result());
        assertEquals(new JsonArray(), RbsBridgeService.importedOwnBookings(blocImporte(), new JsonArray(), new JsonArray()));
    }
}
