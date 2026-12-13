package com.smokylabs.macro

object DynamicCommandPolicy {
    /** A card labelled Express inside Centro is still a manual Centro card. */
    fun directOfferBlocksCenterRefresh(
        centerConfirmed: Boolean,
        directOfferVisible: Boolean
    ): Boolean = !centerConfirmed && directOfferVisible

    fun hasPlausibleScreenBounds(bounds: ScreenRect, width: Int, height: Int): Boolean {
        if (!bounds.isValid || width <= 0 || height <= 0) return false
        if (bounds.right > width || bounds.bottom > height) return false
        if (bounds.right - bounds.left < 20 || bounds.bottom - bounds.top < 12) return false
        val centerY = (bounds.top + bounds.bottom) / 2
        return centerY in (height / 5)..(height * 19 / 20)
    }

    fun validationFailure(
        nowMillis: Long,
        issuedAtMillis: Long?,
        expiresAtMillis: Long?,
        commandId: String?,
        lastExecutedCommandId: String?,
        foregroundPackage: String?,
        didiPackage: String
    ): String? = when {
        expiresAtMillis != null && nowMillis > expiresAtMillis -> "command_expired"
        issuedAtMillis != null && issuedAtMillis > nowMillis + 2_000L -> "invalid_issue_time"
        commandId != null && commandId == lastExecutedCommandId -> "duplicate_command"
        foregroundPackage == null -> "no_active_window"
        foregroundPackage != didiPackage -> "didi_not_foreground"
        else -> null
    }

    fun canRefreshCenter(
        enabled: Boolean,
        executionActive: Boolean,
        centerConfirmed: Boolean,
        directOfferVisible: Boolean,
        evaluationBusy: Boolean
    ): Boolean = enabled &&
        !executionActive &&
        centerConfirmed &&
        !directOfferVisible &&
        !evaluationBusy
}
