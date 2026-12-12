# Wave 1 notes (F4+F5) for waves 2 and 3

Waves 0 and 1 completed on 2 Dec 2026: 394 tests green. ACTUAL signatures to use (they take precedence over the plan where they differ).

## Components (T5, `it.homecinema.tv.ui.components`)
```kotlin
enum class ScrimStyle { Home, Detail, Dim }
@Composable fun BackdropLayer(url: String?, modifier: Modifier = Modifier, scrim: ScrimStyle = ScrimStyle.Detail, fadeMs: Int = 800)
@Composable fun SoftBackdrop(url: String?, modifier: Modifier = Modifier, fadeMs: Int = 300)
class SmallBlurTransformation(private val radius: Int = 8) : coil3.transform.Transformation()
object ComponentImages {
    fun backdrop(context: PlatformContext, url: String): ImageRequest      // 1280x720, no crossfade
    fun softBackdrop(context: PlatformContext, url: String): ImageRequest  // 160x90 EXACT + blur
    fun logo(context: PlatformContext, url: String): ImageRequest          // 800x280 + white tint if dark
    suspend fun preload(context: PlatformContext, request: ImageRequest): Boolean
}
@Composable fun TitleLogo(logoUrl: String?, title: String, maxWidth: Dp, maxHeight: Dp, modifier: Modifier = Modifier, alignment: Alignment = Alignment.BottomStart)
@Composable fun PillButton(text: String, @DrawableRes icon: Int?, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, supporting: String? = null)
@Composable fun RoundIconButton(@DrawableRes icon: Int, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 48.dp)
@Composable fun MetaBadge(text: String, modifier: Modifier = Modifier)
@Composable fun MetaLine(parts: List<String>, badge: String? = null, rating: String? = null, modifier: Modifier = Modifier)
@Composable fun PosterCard(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, imageUrl: String? = null, width: Dp = 140.dp, height: Dp = 210.dp, badgeCount: Int? = null, onFocused: (() -> Unit)? = null)
@Composable fun WideCard(imageUrl: String?, fallbackText: String, onClick: () -> Unit, modifier: Modifier = Modifier, fraction: Float? = null, watched: Boolean = false, onLongClick: (() -> Unit)? = null, onFocused: (() -> Unit)? = null, dimImage: Boolean = false)
@Composable fun CastCircle(name: String, character: String?, photoUrl: String?, modifier: Modifier = Modifier)
@Composable fun SidePanel(visible: Boolean, fromStart: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier, width: Dp = 360.dp, content: @Composable ColumnScope.() -> Unit)
@Composable fun ViewToggle(isList: Boolean, onToggle: (Boolean) -> Unit, modifier: Modifier = Modifier)
@Composable fun TopBar(selected: Section, onSelect: (Section) -> Unit, onMenu: () -> Unit, selectedTabFocus: FocusRequester, modifier: Modifier = Modifier, status: (@Composable () -> Unit)? = null)
// Section (HOME, MOVIES, SERIES) is in TopBar.kt. Public colors in ui.theme: Light, Dark, Raised, Scrim, Glass, Track.
```
- The `modifier` of PosterCard, WideCard, PillButton, RoundIconButton and ViewToggle sits on the node that takes focus (focusRequester/focusProperties/onFocusChanged work there). CastCircle: on the circle.
- Preload backdrops and logos ONLY with `ComponentImages.backdrop/logo` + `ComponentImages.preload` (same cache key, otherwise a black frame appears).
- `WideCard(dimImage = true)` + the show's backdrop + `fallbackText = "E5"` for a missing still.
- `TitleLogo`: fixed-size box; title only when there is no logo or on error.
- `ViewToggle` is a single focusable element (OK switches view); the MENU key is handled by T7.
- `SidePanel`: last child of a full-screen Box; focus on the first element; arrow keys do not leave it; Back → `onDismiss`; giving focus back to the element that opened it is the caller's job.
- `TopBar`: update `selected` immediately and delay only the content by 150 ms. The menu is a 44 dp RoundIconButton. No scale on the tabs (tv-material limitation).
- `@Preview` is not available (ui-tooling-preview is not among the dependencies).

## Catalog (T4, `it.homecinema.tv.ui.catalog`)
- Signatures as in plan §5 T4 (files `CatalogModels.kt`, `SortKey.kt`, `AlphaIndex.kt`, `CollectionGrouper.kt`, `Formats.kt`, `CatalogMapper.kt`, internal `CatalogImages.kt`). In addition: `Formats.shortCode(s, e)` → "S1 E3"; `Formats.code` → "S01 E05" (without a number "S01"); `TechInfo.EMPTY`; constants `CatalogMapper.HOME_ROW_LIMIT=20, CONTINUE_LIMIT=20, HERO_POOL_SIZE=10, HERO_RECENT=5, CAST_LIMIT=15`; `CollectionGrouper.MIN_MEMBERS=2`.
- `TechInfo` uses two-letter language codes ("IT", "EN"): show them as they are ("IT, EN" as in the Cinaura photo).
- Keys: `EpisodeUi.ref.mediaKey` is unique within the show (use it as the LazyRow key); `startEpisodeKey` is a mediaKey; `GridEntry.key` = "c:<id>" for collections, the item key for the others; the show's MediaRef has mediaKey = the show key.
- `SeasonUi.name` = TMDb name or null: the "Season N" / "Specials" labels come from T8's strings.
- Collection with an empty name: `CollectionRef.name == ""` → a fallback label is needed (e.g. the title of the first member + "collection").
- `logoPath` is a TMDb path: the URL is already computed in `CatalogItem.logoUrl`.

## User state (T3, `it.homecinema.tv.user`)
- `UserGraph.repository(ctx)`: call `.start()` (idempotent). Store `filesDir/user/state-default.json`.
- For "Resume"/`startMs` use `UserStateIndex(state.value).progress(ref)` (falls back to tmdbId), NOT `progressOf(mediaKey)`.
- `toggleFavorite` with an episode acts on the show. `setWatched(false)` only removes the mark.

## TMDb (T1, T2)
- `TmdbImages.logo/posterLarge/backdropMedium/backdropSmall` exist (duplicates of `CatalogImages`: unify in T9 if simple).
- On the first launch after the update: ~63 detail-only requests (schema 1 → 2), 0 searches.

## Wave 2 notes for T9
### From T8 (detail pages)
- T8 does not register a BackHandler (only the SidePanel panels). In FilmApp the navigation BackHandler must be composed BEFORE the `when(stack.last())` content, otherwise Back does not close the panels.
- Movie: `onPlay(file, startMs)` with a real startMs (Resume = progress.positionMs) → `Screen.Playback(entry(file), ref = model.ref, startMs)`.
- Episodes: add to `EpisodeUi` in `ui/catalog` the field `resumeMs: Long? = null`, filled in `CatalogMapper.showDetail` with `progress?.positionMs`, and use it in `DetailLogic.episodeStartMs` (ui/detail/DetailActions.kt) — today it is always 0.
- `onClearProgress`: the progress may have been found through the tmdbId fallback: delete it with the key under which it is actually stored (resolve it with UserStateIndex).
- Season chosen in `rememberSaveable(item.key)`: this needs the SaveableStateProvider in FilmApp.
- Show favorites: `toggleFavorite(model.ref)` (type SHOW).
- `Progress` does not say which file it refers to: Resume uses `files.first()`.

### From T6 (Home)
- Wrap Home in `holder.SaveableStateProvider("home") { … }` (section, focus keys, row scroll, rotator index).
- Models: `model = remember(lib, user) { CatalogMapper.home(lib, user, System.currentTimeMillis()) }`, `movies = remember(lib) { CatalogMapper.movies(lib) }`, `shows = remember(lib) { CatalogMapper.shows(lib) }`; `HomeScreen(model, movies, shows, status, tmdb, hasFolder = server != null, …)`.
- Callbacks: `onOpen` MOVIE → `Screen.MovieDetail(item.key)`, SHOW → `Screen.ShowDetail(item.key)`; `onOpenCollection(id)` → `Screen.CollectionGrid(id)`; `onResume(c)` → `Playback` with `ref = c.ref` and `startMs = UserStateIndex(user).progress(c.ref)?.positionMs ?: 0` (the file for the mediaKey must be looked up in the library).
- Menu: REFRESH → `server?.let { repo.refresh(it, force = true) }`; NETWORK → `Screen.Network`; SETTINGS → `Screen.Settings`; PROFILE and ABOUT do nothing (F7).
- In `HomeScreen.kt` delete the final "remove in T9" block (@Deprecated overload, `PosterItem.toCatalogItem`, imports of PosterItem/PosterMapper/SortKey); then remove `Screen.Menu` and `MainMenuScreen.kt`; remove PosterItem/PosterMapper (and PosterItemTest) when nothing uses them.
- The rotator does not reshuffle the pool (CatalogMapper.heroPool already does). T7's CatalogPane already intercepts Back with onPreviewKeyEvent.

### From T7 (grid, list, collections)
- CatalogPane goes right below the TopBar at full width (the panel supplies the 48 dp margins). countLabel = `catalogCountLabel(entries, MediaType.X)`.
- Focus return: the panel saves (rememberSaveable) the item that was opened and gives it focus back on its own when re-entered → this needs the SaveableStateProvider; no external InitialFocus on the panel. `CollectionGridScreen` restores itself inside a SaveableStateProvider with key "collection:<id>".
- The panel consumes Back and MENU when it has focus.
- `Screen.CollectionGrid(id)`: resolve the entry from the output of `CollectionGrouper.group(CatalogMapper.movies(lib))`; if not found, remove the screen from the stack. FilmApp handles Back.
- Delete the old @Deprecated overload `LibraryGrid(items: List<PosterItem>, …)` when nothing uses it.
- The backdrop in list view covers only the panel (not the tab strip): acceptable for now.
