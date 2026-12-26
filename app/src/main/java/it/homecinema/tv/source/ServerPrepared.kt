package it.homecinema.tv.source

import it.homecinema.tv.data.server.PlayFailure

/** The answer of a server asked for a file, before the player is opened. */
sealed interface ServerPrepared {
    class Ready(val media: PlayableMedia) : ServerPrepared
    class Failed(val failure: PlayFailure) : ServerPrepared
}
