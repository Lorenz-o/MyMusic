package com.mymusic

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity

/**
 * Mostra il selettore cartelle di Android e conserva il permesso persistente
 * per leggere i file della cartella scelta, incluse le sottocartelle.
 */
class MusicFolderPickerActivity : ComponentActivity() {

    private val pickerLauncher =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) {
                setResult(Activity.RESULT_CANCELED)
                finish()
                return@registerForActivityResult
            }

            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val saved = prefs.getStringSet(PREFS_KEY, emptySet()).orEmpty().toMutableSet()
                saved.add(uri.toString())
                prefs.edit().putStringSet(PREFS_KEY, saved).apply()
                setResult(Activity.RESULT_OK)
            } catch (error: Exception) {
                setResult(Activity.RESULT_CANCELED)
            }
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pickerLauncher.launch(null)
    }

    companion object {
        const val PREFS_NAME = "mymusic_music_folders"
        const val PREFS_KEY = "selected_tree_uris"
    }
}
