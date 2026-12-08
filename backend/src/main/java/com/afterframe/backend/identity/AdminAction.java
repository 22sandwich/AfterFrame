package com.afterframe.backend.identity;

enum AdminAction {
    ISSUE_INVITATION("INVITATION", null, false),
    REVOKE_INVITATION("INVITATION", "ACTIVE_TO_REVOKED", false),
    DISABLE_MEMBER("USER", "ACTIVE_TO_DISABLED", true),
    RESTORE_MEMBER("USER", "DISABLED_TO_ACTIVE", false);

    final String targetType;
    final String changeKey;
    final boolean recentSignInRequired;

    AdminAction(String targetType, String changeKey, boolean recentSignInRequired) {
        this.targetType = targetType;
        this.changeKey = changeKey;
        this.recentSignInRequired = recentSignInRequired;
    }
}
