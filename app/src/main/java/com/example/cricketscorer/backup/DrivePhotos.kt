package com.example.cricketscorer.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.api.client.googleapis.extensions.android.gms.auth.GoogleAccountCredential
import com.google.api.client.http.ByteArrayContent
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import com.google.api.services.drive.model.File
import com.google.api.services.drive.model.Permission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Match photos in the Google Drive of whoever adds them, in a folder "Wickt match photos" they can
 * see and tidy up themselves. Each photo is shared as "anyone with the link can view", which is
 * what lets the other phones and the web page show it.
 *
 * Uses the drive.file permission: the app only ever sees files it created itself.
 */
class DrivePhotos(private val appContext: Context) {

    class Uploaded(val fileId: String, val width: Int, val height: Int)

    private val photoScope = Scope(DriveScopes.DRIVE_FILE)

    /** The Google account that already allowed this, or null: ask with [signInIntent]. */
    fun account(): GoogleSignInAccount? =
        GoogleSignIn.getLastSignedInAccount(appContext)?.takeIf { GoogleSignIn.hasPermissions(it, photoScope) }

    fun signInIntent(): Intent {
        val last = GoogleSignIn.getLastSignedInAccount(appContext)
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN).requestEmail().requestScopes(photoScope)
        // Already signed in for backups: keep that account and its permission.
        val backup = Scope(DriveScopes.DRIVE_APPDATA)
        if (last != null && GoogleSignIn.hasPermissions(last, backup)) {
            options.requestScopes(backup)
            last.email?.let { options.setAccountName(it) }
        }
        return GoogleSignIn.getClient(appContext, options.build()).signInIntent
    }

    /** Null when signing in worked, else a message for the user. */
    fun signInProblem(result: Intent?): String? = try {
        GoogleSignIn.getSignedInAccountFromIntent(result).getResult(ApiException::class.java)
        if (account() != null) null else "Allow Wickt to add files to your Google Drive, or photos can't be added."
    } catch (e: ApiException) {
        when (e.statusCode) {
            12501 -> "Sign-in was cancelled."
            7 -> "No internet connection. Try again when you are online."
            10 -> "Google sign-in isn't set up for this version of the app (error 10)."
            else -> "Google sign-in failed (error ${e.statusCode})."
        }
    }

    private fun service(account: GoogleSignInAccount): Drive {
        val credential = GoogleAccountCredential.usingOAuth2(appContext, listOf(DriveScopes.DRIVE_FILE))
        credential.setSelectedAccount(requireNotNull(account.account) { "This Google account can't be used on this phone." })
        return Drive.Builder(NetHttpTransport(), GsonFactory.getDefaultInstance(), credential)
            .setApplicationName("Wickt: The Cricket Scorer").build()
    }

    private fun folderId(drive: Drive): String {
        val found = drive.files().list()
            .setSpaces("drive")
            .setQ("name = '$FOLDER' and mimeType = '$FOLDER_TYPE' and trashed = false")
            .setFields("files(id)")
            .execute()
        found.files?.firstOrNull()?.id?.let { return it }
        val folder = File().apply {
            name = FOLDER
            mimeType = FOLDER_TYPE
        }
        return drive.files().create(folder).setFields("id").execute().id
    }

    /** Shrinks the picture, puts it in the user's Drive and shares it. Throws when that fails. */
    suspend fun upload(account: GoogleSignInAccount, uri: Uri, title: String): Uploaded = withContext(Dispatchers.IO) {
        val bitmap = requireNotNull(PhotoUtils.load(appContext, uri, MAX_SIDE)) { "This file isn't a picture." }
        val drive = service(account)
        val details = File().apply {
            name = "$title.jpg"
            parents = listOf(folderId(drive))
        }
        val id = drive.files().create(details, ByteArrayContent("image/jpeg", PhotoUtils.jpeg(bitmap, 82))).setFields("id").execute().id
        try {
            val everyone = Permission().apply {
                type = "anyone"
                role = "reader"
            }
            drive.permissions().create(id, everyone).execute()
        } catch (e: Exception) {
            // Nobody else could see it, so don't leave it behind.
            runCatching { drive.files().delete(id).execute() }
            throw e
        }
        Uploaded(id, bitmap.width, bitmap.height)
    }

    suspend fun delete(account: GoogleSignInAccount, fileId: String) {
        withContext(Dispatchers.IO) { service(account).files().delete(fileId).execute() }
    }

    private companion object {
        const val FOLDER = "Wickt match photos"
        const val FOLDER_TYPE = "application/vnd.google-apps.folder"
        const val MAX_SIDE = 2048
    }
}
