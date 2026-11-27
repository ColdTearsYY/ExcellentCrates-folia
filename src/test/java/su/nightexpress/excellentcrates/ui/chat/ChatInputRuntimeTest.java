package su.nightexpress.excellentcrates.ui.chat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatInputRuntimeTest {

    @Test
    void restorationIsSkippedWhenAnotherMenuOrDialogOwnsThePlayer() {
        assertTrue(ChatInputRuntime.shouldRestore(false, false));
        assertFalse(ChatInputRuntime.shouldRestore(true, false));
        assertFalse(ChatInputRuntime.shouldRestore(false, true));
        assertFalse(ChatInputRuntime.shouldRestore(true, true));
    }
}
