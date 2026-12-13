package com.smokylabs.macro

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.util.Log

/**
 * Entrada IPC para comandos de SuperRuta.
 *
 * La identidad se valida con el UID real de Binder y la firma instalada. No usa
 * permisos personalizados, por lo que la instalación de los dos APK no depende
 * de un orden específico.
 */
class AutoRutaCommandProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val appContext = requireNotNull(context).applicationContext
        if (method != METHOD_EXECUTE) {
            return receipt(accepted = false, reason = "unsupported_method")
        }

        val callingUid = Binder.getCallingUid()
        if (!isTrustedSuperRutaCaller(callingUid)) {
            Log.w(TAG, "COMMAND_CALL_REJECTED uid=$callingUid")
            AutoRutaLogger.log(
                appContext,
                "command_call_rejected",
                mapOf("reason" to "untrusted_caller", "callingUid" to callingUid)
            )
            throw SecurityException("Caller is not the signed SuperRuta app")
        }

        val sequenceJson = extras?.getString(EXTRA_SEQUENCE)
            ?: return receipt(accepted = false, reason = "missing_sequence")
        val sequence = MacroCommandReceiver().receiveSequence(appContext, sequenceJson)
            ?: return receipt(accepted = false, reason = "invalid_sequence")

        return receipt(
            accepted = true,
            commandId = sequence.commandId,
            offerId = sequence.offerId,
            action = sequence.action
        )
    }

    private fun isTrustedSuperRutaCaller(callingUid: Int): Boolean {
        val appContext = requireNotNull(context)
        val packageManager = appContext.packageManager
        val packages = packageManager.getPackagesForUid(callingUid)?.toSet().orEmpty()
        return SUPER_RUTA_PACKAGE in packages &&
            packageManager.checkSignatures(callingUid, Process.myUid()) ==
            PackageManager.SIGNATURE_MATCH
    }

    private fun receipt(
        accepted: Boolean,
        reason: String? = null,
        commandId: String? = null,
        offerId: String? = null,
        action: String? = null
    ) = Bundle().apply {
        putBoolean(KEY_ACCEPTED, accepted)
        reason?.let { putString(KEY_REASON, it) }
        commandId?.let { putString(KEY_COMMAND_ID, it) }
        offerId?.let { putString(KEY_OFFER_ID, it) }
        action?.let { putString(KEY_ACTION, it) }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.smokylabs.macro.command"
        const val METHOD_EXECUTE = "execute"
        const val EXTRA_SEQUENCE = "sequence"
        const val KEY_ACCEPTED = "accepted"
        const val KEY_REASON = "reason"
        const val KEY_COMMAND_ID = "commandId"
        const val KEY_OFFER_ID = "offerId"
        const val KEY_ACTION = "action"

        private const val SUPER_RUTA_PACKAGE = "com.smokylabs.superruta"
        private const val TAG = "AutoRutaCommandProvider"
    }
}
