package org.telegram.ui;


import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

/** Read the current Telegram theme without touching any Telegram account. */
final class EnterpriseStyle {
    final int background = Theme.getColor(Theme.key_windowBackgroundWhite);
    final int text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
    final int muted = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
    final int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText);
    final int button = Theme.getColor(Theme.key_chats_actionBackground);
    final boolean dark = Theme.isCurrentThemeDark();
    final int back = R.drawable.ic_ab_back;
}
