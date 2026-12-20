# Kinora user profiles: implementation plan (Opus, read-only)

Paths are relative to `/Users/antonior/Documents/Claude/app film/app/src/`:
- `SRC` = `main/java/it/homecinema/tv`
- `RES` = `main/res`
- `TEST` = `test/java/it/homecinema/tv`

I edited nothing and did not open `local.properties`.

**The tvOS reference screenshots are not in the repo.** `docs/reference/*.jpg` contains only screens of other apps. The coordinator must pass the owner's two tvOS screenshots to whoever builds the mockups. The style below comes from the owner's description.

## 0. What exists today

- **User state is already built for profiles.**
  - `user/model/UserState.kt` has a `profileId` field (default `"default"`).
  - `JsonUserStateStore.fileFor(filesDir, profileId)` gives `filesDir/user/state-<id>.json`, written atomically (tmp file, then move).
  - `UserGraph` is a single repository per process; `start()` can run only once.
  - `MainActivity.onStop` calls `flush()`.
- **Personal prefs are global plain SharedPreferences:**
  - `LanguagePrefs`: file `language_prefs`, key `language`. It is read synchronously in `MainActivity.attachBaseContext`. A change goes through `commit()` and `recreate()`, and reopening Settings uses `requestReopenSettings`.
  - `SubtitlePrefs`: file `subtitle_prefs`, keys `size`, `color`, `background`, `edge`.
  - `ViewPrefs`: DataStore `view_prefs`.
- **Metadata language** is the key `metadata_language` in the `tmdb` DataStore (`data/tmdb/MetadataLanguageStore.kt`). It is read by the singleton `MetadataLanguageSetting` in `LibraryGraph`, which has a `loaded` flag and a one-time legacy decision.
- **Shared prefs that stay shared:** `UiPrefs.launchAnimation` (it is read before any profile exists) and `PlayerPrefs.onlineSegments` (TheIntroDB, next to TMDb).
- **Why a metadata language change is expensive:** `FilmApp` calls `metaLanguage.set()` and then `repo.rematch(cancelRunning = true)`. `MetadataEnricher.needsRefresh` marks every matched title whose `metaLanguage` differs from the target. That costs:
  - 1 details call per movie;
  - 1 + ceil(extra seasons / 20) calls per show (`TmdbHttpApi.MAX_APPENDS = 20`);
  - no searches;
  - a rewrite of `library.json` every 5 items;
  - new poster and logo downloads, because TMDb picks them per language and Coil caches by URL.

  With the owner's library (about 45 movies and a few shows) that is about 50 to 60 calls through `RateLimiter(20)` with parallelism 3. Expect roughly 10 to 30 s on the stick, with titles switching language one by one. **It would happen on every switch between two profiles with different languages.**
  - `refreshShow` calls `api.show` directly and never reads `knownShows`. Only `refreshMovie` and `processShow` reuse known metadata.
- **Home layout:**
  - `TopBar` puts the burger at `CenterStart`, the tabs centred, and the `status` slot (`LibraryStatusLine`) at `CenterEnd`. That is where the avatar has to go.
  - `MenuAction.PROFILE` exists in `ui/home/SideMenu.kt` with the static string `home_menu_profile_name` ("Profile 1"). FilmApp ignores it.
- **Other pieces:**
  - `TextEntryDialog` is hard-wired to `KeyboardType.Uri` and no capitalisation.
  - The confirm-dialog pattern to copy is in `NetworkScreen.kt` around line 133.
  - API 28 has no `RenderEffect`, so there is no real blur.
  - The app's English uses US spelling ("Favorites").

## 1. Data model and storage

### Profile registry

New package `SRC/profile/`.

```kotlin
@Serializable data class ProfilesFile(
  val version: Int = 1,
  val profiles: List<Profile> = emptyList(),   // creation order = display order
  val lastProfileId: String? = null,
  val legacyClaimed: Boolean = false,          // true once "default" has been issued
  val nextId: Int = 1)                         // ids "p1","p2",… never reused
@Serializable data class Profile(
  val id: String, val name: String,
  val avatar: String? = null,                  // stable AvatarArt id, null = initial
  val color: String,                           // stable palette id
  val createdMs: Long)
```

- **`JsonProfilesStore`** writes `filesDir/profiles/profiles.json`.
  - Copy the `JsonUserStateStore` pattern exactly: Mutex, `.tmp` + `fd.sync()` + `ATOMIC_MOVE`, quarantine to `.bad` on a parse error, a version above 1, or a version below 1.
  - This write is the **single commit point** for every profile operation.
- **`ActiveProfilePrefs`** is a SharedPreferences file `profile_prefs` with key `prefs_owner`, written with `commit()`.
  - It holds the id whose personal prefs are "live": the last real profile. It is never `guest`.
  - It is read synchronously by `LanguagePrefs` in `attachBaseContext`.

### Per-profile prefs: key suffix, no copying

Profile `"default"` keeps the exact legacy keys. Every other profile uses `key + "@" + id`. Add one pure helper:

```kotlin
object ProfileKeys { fun key(base: String, profileId: String) = if (profileId == "default") base else "$base@$profileId" }
```

Change these files:
- `LanguagePrefs.get/save`: key `ProfileKeys.key("language", owner)`, where `owner = ActiveProfilePrefs.owner(ctx) ?: "default"`.
- `SubtitlePrefs.load/save`: the same, for all 4 keys.
- `ViewPrefs`: build the `stringPreferencesKey` with a profileId taken from the session.
  - Keep one DataStore per file. Never create a DataStore per profile.
  - The legacy boolean fallback applies only to `"default"`.
- `MetadataLanguageStore`: key `metadata_language` suffixed the same way, in the same `tmdb` DataStore.
  - The `hasLegacyLibrary` decision in `MetadataLanguageSetting.load()` applies only to `"default"`.
  - A new profile with no saved value starts at `SYSTEM`.

### Migration: none to perform, and crash-safe by construction

- The first profile ever created gets id `"default"` and `legacyClaimed = true`, in one atomic registry write.
- Because the existing `state-default.json`, the legacy pref keys and the view prefs already belong to `"default"`, no data moves.
- If the app crashes before the write, nothing has changed and the next attempt redoes it. After the write, migration is complete.
- If the user enters as Guest first, legacy data stays untouched until the first profile is created. That matches "goes to the first profile".
- After `"default"` is deleted it is never issued again. Later ids are `"p$nextId"`.
- A downgrade to 0.7.0 still finds `state-default.json` and the legacy keys.

### Deletion

1. Write the registry without the profile. This is the commit point.
2. Delete `state-<id>.json`, its `.tmp` and its `.bad`.
3. Remove the suffixed keys from `language_prefs`, `subtitle_prefs`, `view_prefs` and `tmdb`. For `"default"`, remove the unsuffixed keys.
4. Drop the cached repository in `UserGraph`.

**Startup sweep:** if the registry loaded cleanly and `legacyClaimed` is true, delete `user/state-*.json` files whose id is not in the registry. That finishes any deletion a crash interrupted.
- Never sweep when the registry was quarantined or failed to load.
- Never touch `state-default.json` while `legacyClaimed` is false.

### UserGraph refactor

```kotlin
object UserGraph {
  fun repositoryFor(context, profileId: String): UserStateRepository // cached per id in a map, started once
  fun guest(): UserStateRepository   // new instance with GuestUserStateStore (load()=UserState(profileId="guest"), save no-op)
  fun forget(profileId: String)
}
```

- Caching per id keeps A→B→A on the same in-memory instance, so there is no stale file read.
- A late `reportProgress` from a disposing player through an old lambda still writes to the correct profile's file.
- Guest: a new instance on every guest entry, never cached past a switch. Progress therefore vanishes on switch or exit.

### ProfileSession

`SRC/profile/ProfileSession.kt` is a process singleton (in `ProfileGraph`), so it survives `recreate()`.

```kotlin
sealed interface Active { data class User(val profile: Profile) : Active; data object Guest : Active }
val active: StateFlow<Active?>          // null = must pick
val userRepo: StateFlow<UserStateRepository?>
val epoch: StateFlow<Int>               // ++ on every switch (FilmApp keys navigation on it)
suspend fun select(target: Active): SwitchOutcome  // SwitchOutcome(needsRecreate: Boolean)
```

`select(target)` runs these steps in order:
1. `flush()` the current repository and await it.
2. If the target is a real profile:
   - write `ActiveProfilePrefs.owner = id` (`commit`);
   - write `lastProfileId` to the registry;
   - call `metaLanguage.reloadFor(id)` (see §2);
   - `needsRecreate` = the target's UI language differs from the one the activity is currently showing.
3. If the target is Guest: keep the owner unchanged. The guest reads the last profile's languages and subtitle style read-only (see §5).
4. Publish the new repo and call `start()` on it.
5. Increment `epoch`.

`MainActivity.onStop` flushes `ProfileSession.userRepo.value`.

## 2. Per-profile metadata language without re-downloading

The library stays shared (one `library.json`). Add a per-language **sidecar cache**.

- **File:** `filesDir/library/meta-<tag>.json`, using `MetaCacheFile(version, language, movies: Map<Int, MovieMeta>, shows: Map<Int, CachedShow(meta: ShowMeta, episodes: List<EpisodeMeta>)>)`.
  - Store: `SRC/library/store/JsonMetaCacheStore.kt`, written atomically like the other stores.
  - Pure logic: `SRC/library/tmdb/MetaLanguageCache.kt`:
    - `snapshot(library, lang)` keeps only matched items whose `metaLanguage == lang` and `metaSchema == CURRENT`.
    - `merge(old, new, keepIds)` drops tmdbIds that are no longer in the library.
    - `swap(library, cache)` replaces `meta` for movies, and for shows replaces `meta` plus each episode's `meta` by (season, episode). It changes nothing else, `match` included.
- **Wiring in `MetadataEnricher.enrich`:** add an optional constructor parameter `metaCache: MetaCacheStorage? = null`. The default keeps all current tests valid.
  1. Read `language`.
  2. If any item's language differs from it, write `snapshot(library, eachLanguagePresent)` into those caches first. This seeds the caches on upgrade.
  3. `library = swap(library, cache(language))` and call `onUpdate(library)` once, so the swap shows at once.
  4. Do this **before** the `api == null` / no-key check. Cached text then still applies without a key.
  5. Continue as today. Swapped items are no longer `needsRefresh`, and the 7-day missing-episode rule still applies as usual.
  6. At the end, if availability is `AVAILABLE`, merge-save `snapshot(result, language)`.
  - Also make `refreshShow` reuse `knownShows[id]` when it covers every numbered episode of the item. It does not today.
- **Cost after this:**
  - The first time a profile uses a new language, the cold cost in §0 is paid once.
  - From then on a switch costs 0 TMDb calls, one `library.json` rewrite, and image fetches only when the Coil disk cache (250 MB) has evicted them.
  - Size per cache file is about the metadata share of `library.json`, at most 5 files.
- **`MetadataLanguageSetting`:** add `suspend fun reloadFor(profileId: String)`. It resets `loaded` and reads through a storage that now takes a profileId. The UI locale lambda already follows `LanguagePrefs`, which follows the owner.
  - `FilmApp` / `ProfileSession`, after `select`: if `effective()` changed, call `repo.rematch(cancelRunning = true)`. A running *refresh* is waited for (existing behaviour).
- **Cold start:** `repo.start(server)` must wait until a profile is chosen, so the first refresh never enriches in the wrong language.
  - Keep `store.load()`, `keys.load()` and the library *read* running during the picker.
  - Split `LibraryRepository.start` into `load()` (publish the saved library) and the refresh trigger, or simply call `start()` after the pick. I recommend the simple option, since the picker takes seconds.

## 3. Launch flow, lifecycle, switching

- **Launch animation:**
  - `MainActivity` is unchanged; the intro still gates `homeReady`.
  - In `FilmApp`, a new root branch: if `ProfileSession.active == null`, compose `ProfilePickerScreen`; otherwise compose today's content.
  - The picker therefore appears under the intro's fade-out, and the intro keeps eating keys (`LaunchIntroGate`) while it plays.
  - The registry load (a few KB) is awaited in the same `LaunchedEffect`. While it loads, show only the black background, never Home.
  - Initial focus goes to `lastProfileId` (or "Add Profile" when there are no profiles), requested after the intro ends.
- **"Every launch":** the picker shows whenever `ProfileSession.active == null`. That means a cold process start, including a restore after process death.
  - Returning from background or the screensaver in the same process keeps the profile: `onStop` flushes, `onStart` calls `refreshIfStale`, and there is no picker.
  - Back on the launch picker finishes the activity.
- **After the pick:**
  1. Call `select()`.
  2. If `needsRecreate`, save nothing more, set the `requestReopen` target to Home and call `activity.recreate()`. This generalises `LanguagePrefs.requestReopenSettings` into `requestReopen(target: Home | Settings)`.
  3. Call `repo.start(server)`.
- **Switching in-session** (only from the Home avatar, the side menu, or Settings > Profiles; never reachable from the player):
  - `select()`, then reset navigation: wrap the stack and `rememberSaveableStateHolder` in `key(epoch)`, so focus keys, the selected section and scroll from the previous profile are dropped. Server, login state and library stay outside the key.
  - If a scan is running, it continues (the library is shared).
  - If the metadata language changed, rematch as in §2. The status line shows "Metadata x/y" only for uncached titles.
- **Player edge case:** a switch never happens while the player is on the stack, because the switcher is only on Home and Settings. The `PlayerScreen.onDispose` `reportProgress` uses its captured repo, which is safe thanks to the per-id cache.

## 4. Avatars: original art

`SRC/ui/profile/AvatarArt.kt` draws each avatar with Compose `Canvas` primitives (circles, ovals, rounded rects, few-point `Path`s) in a 100×100 unit box, scaled to size. Do not use vector XML: hand-written paths are error-prone. Each glyph is white (`Light`) with `Dark` at 60% for details, on a coloured circle.

- **12 ids, stable and never renamed:**
  - `popcorn` (bucket with stripes and 3 puffs)
  - `clapper` (board plus slanted top bar)
  - `reel` (ring with 5 holes)
  - `cat`, `fox`, `owl`, `panda`, `penguin`, `bear` (round head, ears and eyes)
  - `robot` (rounded square head, antenna, 2 square eyes)
  - `alien` (oval head, 2 large almond eyes)
  - `rocket`
- **8 palette ids**, each a two-stop vertical gradient: `blue` 0A84FF→0040DD, `green` 30D158→248A3D, `orange` FF9F0A→C93400, `pink` FF375F→D70015, `purple` BF5AF2→8944AB, `teal` 64D2FF→0071A4, `yellow` FFD60A→B25000, `graphite` 8E8E93→48484A.
- A new profile gets the first colour not used by other profiles.
- **Guest:** `graphite`, with the existing `R.drawable.ic_person` at 50% of the diameter.
- **No avatar:** the name's first grapheme, uppercased. Use `BreakIterator.getCharacterInstance()` and `uppercase(Locale.getDefault())`. Font: Inter SemiBold at 45% of the diameter.
- One composable: `ProfileAvatar(profile|guest, size: Dp, focused: Boolean, current: Boolean)`.
  - When `current` is true, add a green 30D158 check badge at the bottom right (28% of the diameter, white check, 2 dp dark ring).
  - Focus: scale 1.1 (`FOCUSED_BUTTON_SCALE`-style), 3 dp `Light` ring, soft shadow.

## 5. Screens, layout and focus

All screens use 960×540 dp, 48/27 dp safe margins and the existing theme tokens.

1. **Profile picker** (`ui/profile/ProfilePickerScreen.kt`). This is also the first-run screen.
   - **Background:** `Dark` plus 3 large painted radial gradients in the profiles' colours at 35% alpha, blurred by size (radius about 400 dp), plus a 40% black scrim.
   - **Title:** centred `displaySmall`.
     - With profiles: "Who's watching?".
     - With none: "Welcome to Kinora", with the body text `profiles_welcome_body` below it.
   - **Items:** profiles, then "Add Profile" (only if fewer than 8), then "Guest".
     - Pure `PickerLayout.rows(n)`: n ≤ 6 gives one row; otherwise two rows of ceil(n/2) and the rest, centred.
     - Circle sizes: 112 dp in one row, 88 dp in two rows, 24 dp gaps.
     - Names below each circle: `titleMedium`, 1 line with ellipsis. Light at 70%, or 100% when focused.
     - "Add Profile" is a translucent circle (`BarGlass` plus `GlassStroke`) with a "+".
   - **Focus:** D-pad between circles. Down and Up move between the two rows. Back finishes the activity.
2. **Create / edit profile** (`ProfileEditScreen.kt`, used as `Screen.ProfileEdit(id?)`).
   - **Left column (300 dp):** a 160 dp preview avatar, live, with the name under it.
   - **Right column:**
     - `MenuRow` "Name", with the current value. It opens `TextEntryDialog` with new parameters: `keyboardType = Text`, `capitalization = Words`, `maxLength = 20`, and `imeAction` Done. Defaults keep today's behaviour.
     - "Avatar": a 7×2 grid of 56 dp circles (the "Initial" choice first, then the 12 glyphs). Each shows the current colour.
     - "Colour": a row of 8 swatches of 32 dp.
     - Buttons: `PillButton` "Save" (primary) and "Cancel". In edit mode, also "Delete Profile" as a plain row at the bottom.
   - **Create mode:** the name dialog opens automatically once. Save is disabled until `ProfileRules.validateName` is OK; the error shows as one line under Name.
   - **Focus order:** Name → grid → swatches → Save. Initial focus is Name. Back is the same as Cancel.
   - **After save:**
     - From the picker: `select()` the new profile.
     - From the switcher or Settings: switch to it too. This is an open question below.
   - **Fire TV keyboard:** the dialog's field holds focus, so the Amazon IME opens. Done confirms. Down moves to OK, which is existing behaviour.
3. **Quick switcher** (`ProfileSwitcher.kt`). It opens from the Home avatar and from the side menu's Profile entry.
   - A right-side `SidePanel(fromStart = false, width = 360.dp)` styled like the tvOS Control Center profile panel.
   - Title "Profiles".
   - A 3-column grid of 72 dp avatars with names: profiles, then Guest, then "Add Profile" (only if fewer than 8). The current one has the green check.
   - A bottom row "Profile Settings" opens Settings > Profiles.
   - Initial focus is the current profile. Selecting the current one only closes the panel. Back closes it and returns focus to the avatar button.
4. **Home avatar** (in `TopBar`).
   - Add an optional `profile: (@Composable () -> Unit)?` slot at `CenterEnd`: a 36 dp (`ChromeHeight`) `ProfileAvatar` button with no glass. When focused: scale 1.05 and a `Light` ring.
   - Move the status pill to `CenterEnd` with end padding 36 + 12 dp.
   - **Focus:**
     - Right from the last tab reaches the avatar. The status pill is not focusable.
     - Left from the avatar goes into the TabRow, whose `focusRestorer(selectedTabFocus)` lands on the **selected** tab, so the section does not change. Verify on the stick; if it misbehaves, add `focusProperties { left = selectedTabFocus }`.
     - Down from the avatar goes to `focusProperties { down = <same target as tabs' Down> }`.
     - Up from the rows is unchanged (`upFocus`).
   - The side menu's PROFILE entry shows the current name and avatar in `supportingContent` and `leadingContent`. Delete the `home_menu_profile_name` string.
5. **Settings first row** (`SettingsScreen`). A new first `MenuRow` with a 40 dp avatar in `leadingContent` (the row already supports leading content; add an avatar slot), the profile name as the label, and the value "Profiles". It opens `Screen.Profiles`. Initial focus moves to this row.
6. **Profile settings** (`ProfilesScreen.kt`, `ScreenScaffold("Profiles")`):
   - Header: 96 dp avatar and the current name.
   - Rows: "Edit Profile" (edit screen), "Delete Profile" (confirm dialog).
   - Section "Other profiles": one row per other profile (avatar and name). Selecting a row switches to that profile.
   - "Add Profile", disabled at 8 with the value "Up to 8 profiles".
7. **Delete confirmation:** a dialog in the `NetworkScreen` remove pattern.
   - Title `profiles_delete_title`, body `profiles_delete_body`.
   - Buttons "Cancel" (initial focus) and "Delete" (error-red text).
   - On confirm: delete as in §1, clear `ProfileSession.active` (repo set to null, no flush of the deleted profile), then navigate to the picker. If it was the last profile, the picker shows the Welcome state; legacy data is not reclaimed.
8. **Guest limits:**
   - The Settings first row shows the Guest avatar, "Guest" and the value "Nothing is saved".
   - The Profiles screen for a guest shows "Create Profile" and the list of profiles to switch to. There is no Edit or Delete.
   - The rows Interface language, Subtitles and TMDb > Metadata language are disabled, with the supporting text `profiles_guest_locked`. They show the owner profile's values.
   - Network, TMDb key and TheIntroDB stay usable: they are shared.
   - Favourites, watched state, progress and track memory work in memory and vanish on switch or exit.

New `Screen` entries in FilmApp: `Profiles`, `ProfileEdit(id: String?)`, plus their `screenKeyOf` entries. The picker is the root branch, not a stack entry.

## 6. Strings

Put them in a new `strings_profiles.xml` in each of `values`, `values-it`, `values-es`, `values-de` and `values-fr`. Delete `home_menu_profile_name` from all 5 locales. `StringResourcesTest` checks parity automatically.

| key | en | it | es | de | fr |
|---|---|---|---|---|---|
| profiles_who | Who's watching? | Chi guarda? | ¿Quién está viendo? | Wer schaut zu? | Qui regarde ? |
| profiles_welcome_title | Welcome to Kinora | Benvenuto in Kinora | Te damos la bienvenida a Kinora | Willkommen bei Kinora | Bienvenue dans Kinora |
| profiles_welcome_body | Create a profile to keep your progress, favorites and settings, or continue as a guest. | Crea un profilo per conservare progressi, preferiti e impostazioni, oppure continua come ospite. | Crea un perfil para guardar tu progreso, favoritos y ajustes, o continúa como invitado. | Erstelle ein Profil, um Fortschritt, Favoriten und Einstellungen zu speichern, oder fahre als Gast fort. | Créez un profil pour conserver votre progression, vos favoris et vos réglages, ou continuez en tant qu'invité. |
| profiles_title | Profiles | Profili | Perfiles | Profile | Profils |
| profiles_add | Add Profile | Aggiungi profilo | Añadir perfil | Profil hinzufügen | Ajouter un profil |
| profiles_create | Create Profile | Crea profilo | Crear perfil | Profil erstellen | Créer un profil |
| profiles_guest | Guest | Ospite | Invitado | Gast | Invité |
| profiles_guest_note | Nothing is saved | Non viene salvato nulla | No se guarda nada | Es wird nichts gespeichert | Rien n'est enregistré |
| profiles_guest_locked | Create a profile to change this | Crea un profilo per modificarlo | Crea un perfil para cambiarlo | Erstelle ein Profil, um dies zu ändern | Créez un profil pour modifier ce réglage |
| profiles_new | New Profile | Nuovo profilo | Nuevo perfil | Neues Profil | Nouveau profil |
| profiles_edit | Edit Profile | Modifica profilo | Editar perfil | Profil bearbeiten | Modifier le profil |
| profiles_name | Name | Nome | Nombre | Name | Nom |
| profiles_name_dialog | Profile name | Nome del profilo | Nombre del perfil | Profilname | Nom du profil |
| profiles_avatar | Avatar | Avatar | Avatar | Avatar | Avatar |
| profiles_avatar_initial | Initial | Iniziale | Inicial | Initiale | Initiale |
| profiles_color | Color | Colore | Color | Farbe | Couleur |
| profiles_save | Save | Salva | Guardar | Speichern | Enregistrer |
| profiles_error_empty | Enter a name | Inserisci un nome | Introduce un nombre | Gib einen Namen ein | Saisissez un nom |
| profiles_error_taken | A profile with this name already exists | Esiste già un profilo con questo nome | Ya existe un perfil con este nombre | Es gibt bereits ein Profil mit diesem Namen | Un profil porte déjà ce nom |
| profiles_error_save | The profile could not be saved | Impossibile salvare il profilo | No se ha podido guardar el perfil | Das Profil konnte nicht gespeichert werden | Impossible d'enregistrer le profil |
| profiles_max | Up to %1$d profiles | Fino a %1$d profili | Hasta %1$d perfiles | Bis zu %1$d Profile | Jusqu'à %1$d profils |
| profiles_current | Current profile | Profilo in uso | Perfil actual | Aktuelles Profil | Profil actuel |
| profiles_others | Other profiles | Altri profili | Otros perfiles | Weitere Profile | Autres profils |
| profiles_settings | Profile Settings | Impostazioni profili | Ajustes de perfiles | Profileinstellungen | Réglages des profils |
| profiles_in_use | In use | In uso | En uso | Aktiv | Actif |
| profiles_delete | Delete Profile | Elimina profilo | Eliminar perfil | Profil löschen | Supprimer le profil |
| profiles_delete_title | Delete "%1$s"? | Eliminare "%1$s"? | ¿Eliminar "%1$s"? | "%1$s" löschen? | Supprimer « %1$s » ? |
| profiles_delete_body | Watched titles, Continue watching, favorites and settings of this profile will be deleted. This can't be undone. | Titoli visti, Continua a guardare, preferiti e impostazioni di questo profilo verranno eliminati. Non si può annullare. | Se eliminarán los títulos vistos, Seguir viendo, los favoritos y los ajustes de este perfil. No se puede deshacer. | Gesehene Titel, Weiterschauen, Favoriten und Einstellungen dieses Profils werden gelöscht. Dies kann nicht rückgängig gemacht werden. | Les titres vus, Reprendre, les favoris et les réglages de ce profil seront supprimés. Cette action est irréversible. |

Notes for the strings:
- In `profiles_delete_body`, replace the "Continue watching" wording in each locale with that locale's exact `home_row_continue` value.
- Use typographic quotes in the XML.
- Reuse the existing `cancel` and `ok` strings.
- No profile string mentions the server; elsewhere keep saying "server", never "PC".

## 7. JVM tests (JUnit4)

All go under `TEST/profile/`, except the enricher test.

- **`ProfileRulesTest`**
  - Name validation: trim, empty, more than 20 characters, duplicate ignoring case, accented names OK.
  - `canAdd` at 7 and 8.
  - Id issuance: the first id is "default"; then p1, p2…; "default" is never reissued.
  - Initial: grapheme for "Élodie" → "É", "👍🏽x" → "👍🏽", and "ßa".
  - Default colour picks the first unused palette id.
- **`JsonProfilesStoreTest`**: round trip, corrupt file → `.bad` and null, higher version → `.bad`, unknown fields ignored, no `.tmp` left behind.
- **`ProfileRepositoryTest`** (with a fake store):
  - Create, rename and delete.
  - A failed save leaves the in-memory state unchanged.
  - Delete removes state files and pref keys (with fake deleters).
  - Deleting the last profile.
  - The sweep removes orphans only when the registry is clean and claimed.
- **`ProfileSessionTest`**:
  - `flush` on the old repo happens before the switch.
  - A→B→A returns the same instance.
  - Guest never calls `save`, and a new guest gets an empty state.
  - `needsRecreate` only when the UI language differs.
  - Metadata rematch is triggered only when the effective language changes.
- **`ProfileKeysTest`**: "default" maps to the legacy key; other ids get the suffix.
- **`PickerLayoutTest`**: rows for n = 1..10; "Add" present only when fewer than 8.
- **`AvatarArtTest`**: ids unique and stable (a snapshot list), every palette id parses.
- **`MetaLanguageCacheTest`** plus an extension of `TEST/library/tmdb/MetadataRefreshTest.kt` (its `FakeApi.calls` counter already exists):
  - Snapshot filters by schema and language.
  - Swap covers movies, shows and episodes.
  - it → en → it makes 0 calls on the return.
  - The swap applies without a key.
  - `refreshShow` reuses `knownShows`.
- **`MetadataLanguageSettingTest`**: `reloadFor`; the legacy decision runs only for "default".

## 8. Phases

Each phase must pass `assembleDebug assembleProfile testDebugUnitTest` and be tried on the stick.

- **P1: plumbing, invisible.**
  - Registry, `ProfileKeys`, the prefs changes, the `UserGraph` per-id cache, and `ProfileSession`.
  - The existing install auto-creates and selects `"default"`, named "Profile 1" for now, with no UI yet.
  - On the stick: Dexter's progress, the favourites "Nord Sud Ovest Est", the subtitle style and the language must all be unchanged.
- **P2: picker, create and guest.**
  - Picker (including first run), the edit screen in create mode, `AvatarArt`, the `TextEntryDialog` parameters, the gated `repo.start`.
  - P1's auto-select is replaced by the picker.
- **P3: Home avatar and switching.**
  - TopBar slot, quick switcher, side menu entry, navigation reset with `key(epoch)`, UI-language recreate.
  - The metadata language stays **shared** in this phase: keep `MetadataLanguageStore` unsuffixed until P5, so trying switches on the stick does not re-download the library.
- **P4: Settings.**
  - First row, Profiles screen, edit, delete dialog, deleting the last profile, the startup sweep, guest limits.
- **P5: per-profile metadata language.**
  - Sidecar cache, the `refreshShow` reuse, `reloadFor`, the suffixed metadata key.
  - On the stick: switch between an IT profile and an EN profile twice. The second switch must show no "Metadata x/y" line.

## 9. Risks

- **Focus:** Left from the avatar into the TabRow could select the last tab and change section; `focusRestorer` should prevent it, but verify on the stick. The Amazon IME in the name dialog, and Back while it is open, also need checking.
- **`recreate()` on switch:** the UI-language change costs about 1 s on the stick. The intro does not replay, because of `LaunchIntroGate.shownThisProcess`.
- **Ordering:** a sweep or delete racing a pending save of the same profile. Order: drop the repo from the cache, cancel its save job (add a `close()` that cancels without writing), then delete the files.
- **Guest can change shared settings** (server, TMDb key). This is acceptable without a PIN, but worth a note to the owner.
- **Cache cost:** the sidecar caches add about 5× the metadata on disk. The first use of each new language still costs the full cold re-fetch.
- **Picker before the library is ready:** gating `repo.start` delays the first scan by however long the user takes to pick.
- **Same title, two languages:** two profiles watching a title with different metadata languages share one `library.json` language at a time. Only the active profile's language is shown, by design.

## 10. Open questions for the owner

1. **Picker after process death:** Fire OS often kills the app in the background. Should the picker show only on a real launch from the launcher, or also then? Default: show it whenever the process restarts.
2. **Single profile:** with exactly one profile, ask anyway or enter directly? Default: ask, since that is what the owner asked for.
3. **Catalog view:** should the grid / list / tiles choice be per profile? Default: per profile ("everything personal").
4. **New profile from the switcher or Settings:** switch to it right away? Default: yes.
5. **Languages of a new profile:** start from "System" or copy the current profile's? Default: System.

## 11. Screens that need a mockup

1. Profile picker with 3 profiles plus Add plus Guest, one row (show the focused state).
2. The same with 8 profiles, two rows.
3. First-run Welcome (no profiles).
4. Create / edit profile with the avatar grid and colour row (plus a variant with the name dialog and the Fire TV keyboard).
5. Home top bar with the avatar at the top right, focused, with the status pill beside it.
6. Quick switcher panel (with the green check).
7. Settings with the profile row first.
8. Profiles settings screen (also the Guest variant).
9. Delete confirmation dialog.
10. A sheet showing all 12 avatars × 8 colours, plus the initial fallback.

### Critical Files for Implementation
- /Users/antonior/Documents/Claude/app film/app/src/main/java/it/homecinema/tv/ui/FilmApp.kt
- /Users/antonior/Documents/Claude/app film/app/src/main/java/it/homecinema/tv/user/UserGraph.kt (and JsonUserStateStore.kt, UserStateRepository.kt)
- /Users/antonior/Documents/Claude/app film/app/src/main/java/it/homecinema/tv/library/tmdb/MetadataEnricher.kt (and MetadataLanguageSetting.kt, library/LibraryGraph.kt, data/tmdb/MetadataLanguageStore.kt)
- /Users/antonior/Documents/Claude/app film/app/src/main/java/it/homecinema/tv/ui/settings/LanguagePrefs.kt (and SubtitlePrefs.kt, ui/library/ViewPrefs.kt, MainActivity.kt)
- /Users/antonior/Documents/Claude/app film/app/src/main/java/it/homecinema/tv/ui/components/TopBar.kt (and ui/home/HomeScreen.kt, ui/home/SideMenu.kt, ui/settings/SettingsScreen.kt, ui/settings/TextEntryDialog.kt)
## Owner decisions (after the plan; these win over the text above)

- Mockups approved: `docs/reference/mockups/prof-*.png` (git-ignored). Match them; where they differ from the plan
  (picker spacing, stronger background gradients, glyph shading with tinted colours and soft shadow), the mockups win.
  Their renderer, with glyph shapes in a 100x100 box, is in `docs/reference/mockups/src/`.
- The open questions in section 10 are settled with the proposed defaults.
- Visual consistency with the existing Apple TV style is mandatory: reuse the app's components and theme tokens.
- Never touch the Fire TV stick without the owner's permission.
