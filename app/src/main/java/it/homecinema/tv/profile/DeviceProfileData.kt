package it.homecinema.tv.profile

import android.content.Context
import it.homecinema.tv.data.tmdb.MetadataLanguageStore
import it.homecinema.tv.source.SourcePrefs
import it.homecinema.tv.ui.library.ViewPrefs
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.ui.settings.PlaybackPrefs
import it.homecinema.tv.ui.settings.PlexReportPrefs
import it.homecinema.tv.ui.settings.SubtitlePrefs

/** State files and personal preferences on the device. */
class DeviceProfileData(private val app: Context) : ProfileData {
    private val files = ProfileFiles(app.filesDir)
    private val metadataLanguage = MetadataLanguageStore(app)

    override suspend fun exists(id: String): Boolean =
        files.exists(id) || LanguagePrefs.has(app, id) || SubtitlePrefs.has(app, id) || ViewPrefs.has(app, id) ||
            PlaybackPrefs.has(app, id) || SourcePrefs.has(app, id) || PlexReportPrefs.has(app, id) || metadataLanguage.load(id) != null

    override suspend fun delete(id: String) {
        files.delete(id)
        LanguagePrefs.remove(app, id)
        SubtitlePrefs.remove(app, id)
        ViewPrefs.remove(app, id)
        PlaybackPrefs.remove(app, id)
        SourcePrefs.remove(app, id)
        PlexReportPrefs.removeProfile(app, id)
        metadataLanguage.remove(id)
    }

    override suspend fun stateFileNames(): List<String> = files.names()

    override suspend fun prefKeys(): List<String> =
        LanguagePrefs.keys(app) + SubtitlePrefs.keys(app) + ViewPrefs.keys(app) + PlaybackPrefs.keys(app) +
            SourcePrefs.keys(app) + PlexReportPrefs.keys(app) + metadataLanguage.keys()
}
