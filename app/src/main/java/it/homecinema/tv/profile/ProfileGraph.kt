package it.homecinema.tv.profile

import android.content.Context
import it.homecinema.tv.library.LibraryGraph
import it.homecinema.tv.source.SourceGraph
import it.homecinema.tv.ui.library.ViewPrefs
import it.homecinema.tv.ui.settings.LanguagePrefs
import it.homecinema.tv.user.UserGraph

/** Manual wiring (no Hilt): a single profile session per process. */
object ProfileGraph {
    @Volatile private var instance: ProfileSession? = null

    fun session(context: Context): ProfileSession =
        instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

    private fun create(app: Context): ProfileSession {
        val data = DeviceProfileData(app)
        val metaLanguage = LibraryGraph.metadataLanguage(app)
        return ProfileSession(
            registry = ProfileRepository(
                JsonProfilesStore(JsonProfilesStore.fileFor(app.filesDir)),
                idInUse = data::exists,
            ),
            data = data,
            forget = UserGraph::forget,
            metadata = SettingProfileMetadata(metaLanguage),
            owner = ActiveProfilePrefs.storage(app),
            repositoryFor = { id -> UserGraph.repositoryFor(app, id) },
            guestRepository = UserGraph::guest,
            languageOf = { id -> LanguagePrefs.effectiveLocale(app, id).toLanguageTag() },
            onGuestChanged = { guest ->
                GuestMode.active = guest
                metaLanguage.readOnly = guest
                ViewPrefs.resetGuestViews()
                SourceGraph.repository(app).resetSession()
            },
            onCreated = { id -> SourceGraph.repository(app).saveChoiceFor(id) },
        )
    }
}
