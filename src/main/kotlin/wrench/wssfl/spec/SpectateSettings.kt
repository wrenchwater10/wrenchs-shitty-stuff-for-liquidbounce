package wrench.wssfl.spec

import net.ccbluex.liquidbounce.config.types.group.ValueGroup

/**
 * The settings of `.spec`. They sit in the add-on config file, so they survive a restart.
 */
object SpectateSettings : ValueGroup("Spectate") {

    /** How close another player has to be for the watch to stop. */
    const val CLOSE_RANGE = 5.0

    /** Stops the watch as soon as another player comes close to you. */
    private var stopNearValue by boolean("StopNear", false)

    val stopNear: Boolean get() = stopNearValue

    fun toggleStopNear() {
        stopNearValue = !stopNearValue
    }

}
