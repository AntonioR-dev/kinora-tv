package it.homecinema.tv.source

/** The backend of each type of source. */
class SourceBackends(
    private val smb: ScanAccess = SmbScanAccess(),
    private val smbMedia: MediaAccess = SmbMediaAccess(),
) {
    fun scanAccess(source: LibrarySource): ScanAccess = when (source) {
        is SmbSource -> smb
    }

    fun mediaAccess(source: LibrarySource): MediaAccess = when (source) {
        is SmbSource -> smbMedia
    }
}
