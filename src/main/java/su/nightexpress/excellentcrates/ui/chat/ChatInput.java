package su.nightexpress.excellentcrates.ui.chat;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.ui.MenuBinding;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.ui.dialog.Dialog;

/** Owned chat-input session state and the menu view to restore when it completes. */
public final class ChatInput {

    private final Dialog dialog;
    private final MenuBinding originalBinding;
    private final Object linkedObject;
    private final int page;

    private UserSession<ChatInput> session;

    ChatInput(@NotNull Dialog dialog, @Nullable MenuBinding originalBinding, @Nullable Object linkedObject, int page) {
        this.dialog = dialog;
        this.originalBinding = originalBinding;
        this.linkedObject = linkedObject;
        this.page = page;
    }

    void attach(@NotNull UserSession<ChatInput> session) {
        this.session = session;
    }

    @NotNull
    public Dialog dialog() {
        return this.dialog;
    }

    @Nullable
    public MenuBinding originalBinding() {
        return this.originalBinding;
    }

    @Nullable
    public Object linkedObject() {
        return this.linkedObject;
    }

    public int page() {
        return this.page;
    }

    @Nullable
    public UserSession<ChatInput> session() {
        return this.session;
    }
}
