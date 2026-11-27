package su.nightexpress.excellentcrates.user;

import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.data.crate.UserCrateData;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CrateUserSynchronizationTest {

    @Test
    void nestedMutationAdvancesRevisionAndRejectsStaleDatabaseSnapshot() {
        CrateUser user = new CrateUser(UUID.randomUUID(), "crate-user");
        UserCrateData current = user.getCrateData("sample");
        long queryRevision = user.getRevision();
        CrateUser staleDatabaseRow = new CrateUser(UUID.randomUUID(), "crate-user", 0L, 0L,
            Map.of(), Map.of(), Map.of("sample", new UserCrateData(0L, 0, 1, 0)));

        current.setOpenings(5);

        assertFalse(user.replaceSynchronizedDataIfUnchanged(staleDatabaseRow, queryRevision));
        assertEquals(5, current.getOpenings());
    }

    @Test
    void publicMapsAndNestedSnapshotsCannotMutateLiveUser() {
        CrateUser user = new CrateUser(UUID.randomUUID(), "crate-user");
        user.setKeys("sample", 3);
        user.getCrateData("sample").setOpenings(2);

        assertThrows(UnsupportedOperationException.class, () -> user.getKeysMap().put("sample", 10));
        assertThrows(UnsupportedOperationException.class, () -> user.getCrateDataMap().clear());
        user.getCrateDataMap().get("sample").setOpenings(20);

        assertEquals(3, user.countKeys("sample"));
        assertEquals(2, user.getCrateData("sample").getOpenings());
    }

    @Test
    void persistenceSnapshotIsDetachedFromLaterMutations() {
        CrateUser user = new CrateUser(UUID.randomUUID(), "snapshot-user");
        user.setKeys("sample", 2);
        user.getCrateData("sample").setOpenings(3);
        CrateUser snapshot = user.snapshotForPersistence();

        user.setKeys("sample", 7);
        user.getCrateData("sample").setOpenings(9);

        assertEquals(2, snapshot.countKeys("sample"));
        assertEquals(3, snapshot.getCrateData("sample").getOpenings());
    }

    @Test
    void idsNormalizeIndependentlyOfDefaultLocale() {
        java.util.Locale previous = java.util.Locale.getDefault();
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
            CrateUser user = new CrateUser(UUID.randomUUID(), "locale-user");
            user.setKeys("ITEM", 4);
            assertEquals(4, user.countKeys("item"));

            UserCrateData data = new UserCrateData();
            data.setOpenings(9);
            CrateUser loaded = new CrateUser(UUID.randomUUID(), "locale-user", 0L, 0L,
                Map.of(), Map.of(), Map.of("ITEM", data));
            assertEquals(9, loaded.getCrateData("item").getOpenings());
        }
        finally {
            java.util.Locale.setDefault(previous);
        }
    }
}
