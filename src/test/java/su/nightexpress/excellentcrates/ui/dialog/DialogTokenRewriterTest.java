package su.nightexpress.excellentcrates.ui.dialog;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import su.nightexpress.nightcore.bridge.dialog.wrap.WrappedDialog;
import su.nightexpress.nightcore.bridge.dialog.wrap.action.WrappedDialogCustomAction;
import su.nightexpress.nightcore.bridge.dialog.wrap.base.WrappedDialogAfterAction;
import su.nightexpress.nightcore.bridge.dialog.wrap.base.WrappedDialogBase;
import su.nightexpress.nightcore.bridge.dialog.wrap.button.WrappedActionButton;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedConfirmationType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedDialogListType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedNoticeType;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogTokenRewriterTest {

    @Test
    void rewritesTopLevelAndNestedActionsAndRestoresLogicalHandlerIdentifiers() {
        AtomicReference<NamespacedKey> received = new AtomicReference<>();
        WrappedDialogBase base = new WrappedDialogBase("title", null, true, false,
            WrappedDialogAfterAction.CLOSE, List.of(), List.of());
        WrappedDialog nested = new WrappedDialog(base,
            new WrappedNoticeType(new WrappedActionButton("nested", null, 150,
                new WrappedDialogCustomAction("nested_action", null))),
            Map.of("nested_action", (viewer, key, nbt) -> received.set(key)));
        WrappedDialog source = new WrappedDialog(base,
            new WrappedDialogListType(List.of(nested), null, 1, 150),
            Map.of("confirm", (viewer, key, nbt) -> received.set(key)));

        WrappedDialog first = DialogTokenRewriter.rewrite(source, "00000000-0000-0000-0000-000000000001");
        WrappedDialog second = DialogTokenRewriter.rewrite(source, "00000000-0000-0000-0000-000000000002");
        WrappedDialogListType firstList = (WrappedDialogListType) first.type();
        WrappedDialog nestedFirst = firstList.dialogs().getFirst();
        String firstNestedAction = ((WrappedDialogCustomAction) ((WrappedNoticeType) nestedFirst.type()).action().action()).id();
        String secondNestedAction = ((WrappedDialogCustomAction) ((WrappedNoticeType)
            ((WrappedDialogListType) second.type()).dialogs().getFirst().type()).action().action()).id();

        assertNotEquals("nested_action", firstNestedAction);
        assertNotEquals(firstNestedAction, secondNestedAction);
        assertSame(base, first.base());
        assertTrue(first.responseHandlers().containsKey(firstNestedAction));

        first.responseHandlers().get(firstNestedAction).handle(null, new NamespacedKey("nightcore_dialogs", firstNestedAction), null);
        assertEquals("nested_action", received.get().getKey());
    }

    @Test
    void rewritesConfirmationActionIdAndHandlerKeyForEachOpen() {
        WrappedDialogBase base = new WrappedDialogBase("title", null, true, false,
            WrappedDialogAfterAction.CLOSE, List.of(), List.of());
        WrappedDialog source = new WrappedDialog(base,
            new WrappedConfirmationType(
                new WrappedActionButton("yes", null, 150, new WrappedDialogCustomAction("accept", null)),
                new WrappedActionButton("no", null, 150, null)),
            Map.of("accept", (viewer, key, nbt) -> {}));

        WrappedDialog first = DialogTokenRewriter.rewrite(source, "session-one");
        WrappedDialog second = DialogTokenRewriter.rewrite(source, "session-two");
        String firstAction = ((WrappedDialogCustomAction) ((WrappedConfirmationType) first.type()).yesButton().action()).id();
        String secondAction = ((WrappedDialogCustomAction) ((WrappedConfirmationType) second.type()).yesButton().action()).id();

        assertNotEquals(firstAction, secondAction);
        assertTrue(first.responseHandlers().containsKey(firstAction));
        assertTrue(second.responseHandlers().containsKey(secondAction));
    }
}
