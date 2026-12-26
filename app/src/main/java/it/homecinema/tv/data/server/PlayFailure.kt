package it.homecinema.tv.data.server

/** Why a file of a server cannot be played. */
enum class PlayFailure { UNREACHABLE, NOT_ALLOWED, SIGN_IN, GONE, OTHER }
