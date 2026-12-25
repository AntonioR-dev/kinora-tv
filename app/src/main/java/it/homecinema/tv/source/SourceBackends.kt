package it.homecinema.tv.source

/** The backend of each type of source. */
class SourceBackends(
    private val local: LocalBackend,
    private val smb: ScanAccess = SmbScanAccess(),
    private val smbMedia: MediaAccess = SmbMediaAccess(),
) {
    fun scanAccess(source: LibrarySource): ScanAccess = when (source) {
        is SmbSource -> smb
        is LocalSource -> local
        is PlexSource -> error("not a folder")
    }

    fun mediaAccess(source: LibrarySource): MediaAccess = when (source) {
        is SmbSource -> smbMedia
        is LocalSource -> local
        is PlexSource -> error("playing from Plex is not supported yet")
    }
}
