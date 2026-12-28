package com.homefolio.app.data.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.homefolio.app.data.mapper.TaxOverrideStore
import com.homefolio.app.data.persistence.AppPreferences
import com.homefolio.database.DatabaseFactory
import com.homefolio.database.HomefolioDatabase
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.scheduledBackupDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "homefolio_scheduled_backup")

/**
 * Scheduled-backup configuration. The folder URI and status live in
 * their own DataStore (not the ledger DB: a restore must not import
 * another phone's folder choice, and delete-all clears this store
 * explicitly). The password lives in a [KeystoreBlob], never here.
 */
data class ScheduledBackupConfig(
    val enabled: Boolean = false,
    val folderUri: String? = null,
    val installId: String? = null,
    val lastSuccessDate: LocalDate? = null,
    val lastStatus: String? = null,
) {
    val isConfigured: Boolean get() = enabled && folderUri != null && installId != null
}

class ScheduledBackupStore(context: Context) {

    private val appContext = context.applicationContext
    private val store = appContext.scheduledBackupDataStore
    private val passwordBlob = KeystoreBlob(
        appContext,
        keyAlias = "homefolio_scheduled_backup_password_v1",
        fileName = "scheduled_backup_password_wrapped.bin",
    )

    val config: Flow<ScheduledBackupConfig> = store.data.map { prefs ->
        ScheduledBackupConfig(
            enabled = prefs[ENABLED] ?: false,
            folderUri = prefs[FOLDER_URI],
            installId = prefs[INSTALL_ID],
            lastSuccessDate = prefs[LAST_SUCCESS_EPOCH_DAY]
                ?.let { LocalDate.ofEpochDay(it) },
            lastStatus = prefs[LAST_STATUS],
        )
    }

    fun hasPassword(): Boolean = passwordBlob.exists()

    /** Caller keeps ownership of [password]; a copy is wrapped and wiped here. */
    fun savePassword(password: CharArray): Boolean {
        if (password.isEmpty()) return false
        val plain = String(password).toByteArray(Charsets.UTF_8)
        return try {
            passwordBlob.write(plain)
        } finally {
            plain.fill(0)
        }
    }

    /** Wiped by the caller ([RoomBackupStore.exportEncrypted] wipes what it is given). */
    fun loadPassword(): CharArray? {
        val plain = passwordBlob.read() ?: return null
        return try {
            String(plain, Charsets.UTF_8).toCharArray()
        } finally {
            plain.fill(0)
        }
    }

    /**
     * Turn scheduled backups on for [folderUri]: persist the SAF
     * grant, write the installation marker (setup is the only place
     * a marker is ever created — Chavanni's rule), save the password,
     * then schedule the worker. Returns a plain status line.
     */
    suspend fun enable(folderUri: Uri, password: CharArray): String {
        val installId = config.first().installId ?: UUID.randomUUID().toString()
        appContext.contentResolver.takePersistableUriPermission(
            folderUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        SafBackupFolder.writeTextFile(
            appContext,
            folderUri,
            ScheduledBackup.MARKER_FILE_NAME,
            ScheduledBackup.markerContent(installId),
        )
        check(savePassword(password)) { "password could not be saved" }
        store.edit { prefs ->
            prefs[ENABLED] = true
            prefs[FOLDER_URI] = folderUri.toString()
            prefs[INSTALL_ID] = installId
            prefs[LAST_STATUS] = "Scheduled backups are on. The first copy " +
                "is written within a day; older copies are kept " +
                "(${ScheduledBackup.DAILY_KEEP} daily, " +
                "${ScheduledBackup.MONTHLY_KEEP} monthly)."
        }
        ScheduledBackupWorker.schedule(appContext)
        return config.first().lastStatus.orEmpty()
    }

    /** Off: stop the worker and forget the password. Copies already written stay. */
    suspend fun disable() {
        ScheduledBackupWorker.cancel(appContext)
        passwordBlob.delete()
        store.edit { prefs ->
            prefs[ENABLED] = false
            prefs[LAST_STATUS] = "Scheduled backups are off. Copies " +
                "already in the folder were left as they are."
        }
    }

    suspend fun recordResult(successDate: LocalDate?, status: String) {
        store.edit { prefs ->
            if (successDate != null) {
                prefs[LAST_SUCCESS_EPOCH_DAY] = successDate.toEpochDay()
            }
            prefs[LAST_STATUS] = status
        }
    }

    /** Delete-all: forget folder, password and schedule. Folder copies are the user's. */
    suspend fun clearAll() {
        ScheduledBackupWorker.cancel(appContext)
        passwordBlob.delete()
        store.edit { it.clear() }
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val FOLDER_URI = stringPreferencesKey("folder_uri")
        val INSTALL_ID = stringPreferencesKey("install_id")
        val LAST_SUCCESS_EPOCH_DAY = longPreferencesKey("last_success_epoch_day")
        val LAST_STATUS = stringPreferencesKey("last_status")
    }
}

/**
 * SAF tree-folder operations via [DocumentsContract] directly (no
 * DocumentFile dependency). Only ever lists, creates, reads the
 * marker from, and deletes own-named copies in the picked folder.
 */
internal object SafBackupFolder {

    data class Child(val documentId: String, val name: String)

    fun listChildren(context: Context, treeUri: Uri): List<Child> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val children = mutableListOf<Child>()
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: continue
                children += Child(id, name)
            }
        }
        return children
    }

    fun readText(context: Context, treeUri: Uri, child: Child): String? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, child.documentId)
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.readBytes().take(4096).toByteArray().toString(Charsets.UTF_8)
        }
    }

    fun writeTextFile(context: Context, treeUri: Uri, name: String, text: String) {
        writeFile(context, treeUri, name, "text/plain", text.toByteArray(Charsets.UTF_8))
    }

    /**
     * Write [bytes] as [name], replacing an existing same-named file
     * (today's copy rewritten after a manual "back up now"). The new
     * file is created and filled before the old one is deleted, so a
     * failure mid-write never leaves the folder with neither copy.
     */
    fun writeFile(
        context: Context,
        treeUri: Uri,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ) {
        val existing = listChildren(context, treeUri).filter { it.name == name }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val created = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mimeType,
            name,
        ) ?: throw IOException("could not create $name in the backup folder")
        try {
            val stream = context.contentResolver.openOutputStream(created, "wt")
                ?: throw IOException("could not open $name for writing")
            stream.use { it.write(bytes) }
        } catch (e: Exception) {
            runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, created)
            }
            throw e
        }
        // Some providers rename on collision ("name (1).hfbackup");
        // that copy would escape retention naming, so fail loudly
        // instead of leaving an unprunable duplicate behind.
        val createdId = runCatching {
            DocumentsContract.getDocumentId(created)
        }.getOrNull()
        val createdName = listChildren(context, treeUri)
            .firstOrNull { it.documentId == createdId }?.name
        if (createdName != null && createdName != name) {
            runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, created)
            }
            throw IOException("the folder renamed the backup to $createdName")
        }
        existing.forEach { old ->
            runCatching {
                DocumentsContract.deleteDocument(
                    context.contentResolver,
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, old.documentId),
                )
            }
        }
    }

    fun deleteChildren(context: Context, treeUri: Uri, names: Collection<String>) {
        if (names.isEmpty()) return
        val wanted = names.toSet()
        listChildren(context, treeUri)
            .filter { it.name in wanted }
            .forEach { child ->
                runCatching {
                    DocumentsContract.deleteDocument(
                        context.contentResolver,
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            child.documentId,
                        ),
                    )
                }
            }
    }
}

/**
 * Daily scheduled-backup worker. Fail-closed at every gate, in
 * Chavanni's order: configured? real (not sample) data? due?
 * password present? folder marker ours? Only then is a copy
 * written — encrypted and read-back-verified by
 * [RoomBackupStore.exportEncrypted] — and retention pruned.
 */
class ScheduledBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val store = ScheduledBackupStore(applicationContext)
        val config = store.config.first()
        if (!config.isConfigured) return Result.success()

        val prefs = AppPreferences(applicationContext).prefs.first()
        // Sample data must never overwrite real backups (Chavanni's
        // data_mode guard); a not-yet-onboarded phone has no ledger.
        if (!prefs.onboarded || prefs.isSample) return Result.success()

        val today = LocalDate.now(IST)
        if (!ScheduledBackup.isDue(config.lastSuccessDate, today)) {
            return Result.success()
        }

        val password = store.loadPassword()
        if (password == null) {
            store.recordResult(
                null,
                "Scheduled backup stopped: its password is no longer " +
                    "saved on this phone. Turn scheduled backups on " +
                    "again in Privacy to set a new one.",
            )
            return Result.failure()
        }

        var db: HomefolioDatabase? = null
        return try {
            val treeUri = Uri.parse(config.folderUri)
            val children = SafBackupFolder.listChildren(applicationContext, treeUri)
            val marker = children.firstOrNull {
                it.name == ScheduledBackup.MARKER_FILE_NAME
            }
            val markerText = marker?.let {
                SafBackupFolder.readText(applicationContext, treeUri, it)
            }
            if (!ScheduledBackup.markerMatches(markerText, config.installId.orEmpty())) {
                password.fill('\u0000')
                store.recordResult(
                    null,
                    "Scheduled backup stopped: the backup folder no " +
                        "longer carries this phone's marker, so nothing " +
                        "was written there. Pick the folder again in Privacy.",
                )
                return Result.failure()
            }

            db = DatabaseFactory.create(applicationContext)
            val backupStore = RoomBackupStore(
                db,
                AppPreferences(applicationContext),
                TaxOverrideStore(applicationContext),
            )
            // Wipes [password]. Read-back-verified inside.
            val bytes = backupStore.exportEncrypted(password)
            ScheduledBackup.fileNamesFor(today).forEach { name ->
                SafBackupFolder.writeFile(
                    applicationContext,
                    treeUri,
                    name,
                    BackupFormat.MIME_TYPE,
                    bytes,
                )
            }
            val names = SafBackupFolder.listChildren(applicationContext, treeUri)
                .map { it.name }
            SafBackupFolder.deleteChildren(
                applicationContext,
                treeUri,
                ScheduledBackup.namesToPrune(names),
            )
            store.recordResult(
                today,
                "Last scheduled backup: $today. " +
                    "Keeping ${ScheduledBackup.DAILY_KEEP} daily and " +
                    "${ScheduledBackup.MONTHLY_KEEP} monthly copies.",
            )
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            password.fill('\u0000')
            throw e
        } catch (e: Exception) {
            password.fill('\u0000')
            // Folder unmounted / permission revoked / disk full: a
            // bounded retry, then the next daily run. Status copy
            // never carries paths or exception text.
            store.recordResult(
                null,
                "Scheduled backup could not write to its folder. " +
                    "Check the folder is still available, then it " +
                    "will try again.",
            )
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry()
            else Result.failure()
        } finally {
            runCatching { db?.close() }
        }
    }

    companion object {
        private const val UNIQUE_NAME = "homefolio-scheduled-backup"
        private const val MAX_RETRY_ATTEMPTS = 3
        private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(
                1,
                TimeUnit.DAYS,
            )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .build()
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniquePeriodicWork(
                        UNIQUE_NAME,
                        ExistingPeriodicWorkPolicy.KEEP,
                        request,
                    )
            }
        }

        fun cancel(context: Context) {
            runCatching {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(UNIQUE_NAME)
            }
        }
    }
}
