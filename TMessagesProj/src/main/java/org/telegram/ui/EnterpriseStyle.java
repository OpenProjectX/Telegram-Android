package org.telegram.ui;

import android.graphics.drawable.Drawable;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;

/** Read the current Telegram theme without touching any Telegram account. */
final class EnterpriseStyle {
    final int background = Theme.getColor(Theme.key_windowBackgroundWhite);
    final int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
    final int muted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
    final int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText);
    final int button = Theme.getColor(Theme.key_chats_actionBackground);
    final int divider = Theme.getColor(Theme.key_divider);
    final int incoming = Theme.getColor(Theme.key_chat_inBubble);
    final int outgoing = Theme.getColor(Theme.key_chat_outBubble);
    final int inText = Theme.getColor(Theme.key_chat_messageTextIn);
    final int outText = Theme.getColor(Theme.key_chat_messageTextOut);
    final boolean dark = Theme.isCurrentThemeDark();
    final int back = R.drawable.ic_ab_back, search = R.drawable.outline_header_search,
            chats = R.drawable.outline_profile_message_24, contacts = R.drawable.msg_contacts,
            settings = R.drawable.msg_settings, compose = R.drawable.floating_pencil,
            group = R.drawable.msg_groups_create, attach = R.drawable.input_attach,
            send = R.drawable.send_plane_24;

    Drawable avatar(long id, String title, int size) {
        AvatarDrawable avatar = new AvatarDrawable();
        avatar.setInfo(id, title, null);
        avatar.setTextSize(size);
        return avatar;
    }
}
