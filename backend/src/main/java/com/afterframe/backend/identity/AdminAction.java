package com.afterframe.backend.identity;

enum AdminAction {
    ISSUE_INVITATION("INVITATION", null, false),
    REVOKE_INVITATION("INVITATION", "ACTIVE_TO_REVOKED", false),
    DISABLE_MEMBER("USER", "ACTIVE_TO_DISABLED", true),
    RESTORE_MEMBER("USER", "DISABLED_TO_ACTIVE", false),
    EDIT_MOVIE("MOVIE", null, false),
    EDIT_DIRECTOR("DIRECTOR", null, false),
    APPLY_CATALOG_IMPORT("CATALOG_IMPORT", "PREVIEW_TO_APPLY", true),
    RECORD_CATALOG_ASSET("CATALOG_ASSET", null, false),
    APPROVE_CATALOG_ASSET("CATALOG_ASSET", "PENDING_TO_APPROVED", true),
    WITHDRAW_CATALOG_ASSET("CATALOG_ASSET", "ASSET_TO_WITHDRAWN", true),
    CHANGE_AI_POLICY("AI_POLICY", "POLICY_UPDATE", true),
    RECORD_RECOVERY_EVIDENCE("SYSTEM_RECOVERY", "RECORD_EVIDENCE", true),
    CHANGE_SITE_SETTINGS("SITE_SETTINGS", "CHANGE_SETTINGS", true);

    final String targetType;
    final String changeKey;
    final boolean recentSignInRequired;

    AdminAction(String targetType, String changeKey, boolean recentSignInRequired) {
        this.targetType = targetType;
        this.changeKey = changeKey;
        this.recentSignInRequired = recentSignInRequired;
    }

    String requiredMemberStatus() {
        return switch (this) {
            case DISABLE_MEMBER -> "ACTIVE";
            case RESTORE_MEMBER -> "DISABLED";
            default -> null;
        };
    }
}
