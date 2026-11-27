package su.nightexpress.excellentcrates.ui.dialog;

import org.bukkit.NamespacedKey;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.nightcore.bridge.dialog.DialogKeys;
import su.nightexpress.nightcore.bridge.dialog.response.DialogResponseHandler;
import su.nightexpress.nightcore.bridge.dialog.wrap.WrappedDialog;
import su.nightexpress.nightcore.bridge.dialog.wrap.action.WrappedDialogAction;
import su.nightexpress.nightcore.bridge.dialog.wrap.action.WrappedDialogCustomAction;
import su.nightexpress.nightcore.bridge.dialog.wrap.button.WrappedActionButton;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedConfirmationType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedDialogListType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedDialogType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedMultiActionType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedNoticeType;
import su.nightexpress.nightcore.bridge.dialog.wrap.type.WrappedServerLinksType;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Rebuilds dialog action identifiers for one display without mutating the reusable source records. */
final class DialogTokenRewriter {

    private DialogTokenRewriter() {
    }

    @NotNull
    static WrappedDialog rewrite(@NotNull WrappedDialog dialog, @NotNull String token) {
        Context context = new Context(token);
        WrappedDialog rewritten = context.rewriteDialog(dialog);
        return new WrappedDialog(rewritten.base(), rewritten.type(), context.handlers);
    }

    private static final class Context {
        private final String token;
        private final AtomicInteger sequence = new AtomicInteger();
        private final Map<String, DialogResponseHandler> handlers = new LinkedHashMap<>();

        private Context(String token) {
            this.token = token.replace("-", "").toLowerCase(Locale.ROOT);
        }

        private WrappedDialog rewriteDialog(WrappedDialog dialog) {
            Map<String, String> identifiers = new HashMap<>();
            dialog.responseHandlers().forEach((identifier, handler) -> {
                String key = this.newIdentifier();
                identifiers.put(identifier.toLowerCase(Locale.ROOT), key);
                this.handlers.put(key, (viewer, ignored, nbt) -> handler.handle(viewer,
                    new NamespacedKey(DialogKeys.NAMESPACE, identifier), nbt));
            });
            WrappedDialogType type = this.rewriteType(dialog.type(), identifiers);
            return new WrappedDialog(dialog.base(), type, dialog.responseHandlers());
        }

        private WrappedDialogType rewriteType(WrappedDialogType type, Map<String, String> identifiers) {
            if (type instanceof WrappedConfirmationType confirmation) {
                return new WrappedConfirmationType(this.rewriteButton(confirmation.yesButton(), identifiers),
                    this.rewriteButton(confirmation.noButton(), identifiers));
            }
            if (type instanceof WrappedMultiActionType multi) {
                return new WrappedMultiActionType(multi.actions().stream()
                    .map(button -> this.rewriteButton(button, identifiers)).toList(),
                    this.rewriteButton(multi.exitAction(), identifiers), multi.columns());
            }
            if (type instanceof WrappedNoticeType notice) {
                return new WrappedNoticeType(this.rewriteButton(notice.action(), identifiers));
            }
            if (type instanceof WrappedServerLinksType links) {
                return new WrappedServerLinksType(this.rewriteButton(links.exitAction(), identifiers),
                    links.columns(), links.buttonWidth());
            }
            if (type instanceof WrappedDialogListType list) {
                return new WrappedDialogListType(list.dialogs().stream().map(this::rewriteDialog).toList(),
                    this.rewriteButton(list.exitAction(), identifiers), list.columns(), list.buttonWidth());
            }
            return type;
        }

        private WrappedActionButton rewriteButton(WrappedActionButton button, Map<String, String> identifiers) {
            if (button == null) return null;
            WrappedDialogAction action = button.action();
            if (action instanceof WrappedDialogCustomAction custom) {
                String id = identifiers.computeIfAbsent(custom.id().toLowerCase(Locale.ROOT), ignored -> this.newIdentifier());
                action = new WrappedDialogCustomAction(id, custom.nbt());
            }
            return new WrappedActionButton(button.label(), button.tooltip(), button.width(), action);
        }

        private String newIdentifier() {
            return "ec_" + this.token + "_" + this.sequence.incrementAndGet();
        }
    }
}
