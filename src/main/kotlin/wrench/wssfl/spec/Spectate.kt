package wrench.wssfl.spec

import net.ccbluex.liquidbounce.features.module.modules.render.ModuleFreeCam
import net.ccbluex.liquidbounce.utils.aiming.data.Rotation
import net.ccbluex.liquidbounce.utils.client.chat
import net.minecraft.ChatFormatting
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * `.spec` watches a player from the outside.
 *
 * The camera sits a few blocks behind the watched player's eyes and looks at them. Its angles are
 * its own, so turning the mouse moves the camera around that player and leaves your own head where
 * it was, which is what other players see. [MixinCamera][wrench.wssfl.mixin.MixinCamera] puts the
 * camera there every frame, and [MixinMouseHandler][wrench.wssfl.mixin.MixinMouseHandler] feeds it
 * the mouse movement that the game would have used for your head.
 */
object Spectate {

    /** How far behind the watched player's eyes the camera sits. */
    private const val DISTANCE = 4.0

    private var target: AbstractClientPlayer? = null

    /** The view the third person switch replaced, put back on stop. */
    private var savedCameraType: CameraType? = null

    /** Where the camera looks from, in degrees. Only the camera uses these. */
    private var yaw = 0f
    private var pitch = 0f

    /**
     * True once the movement keys were let go after the watch started. A key that is still held
     * from before must not end the watch at once.
     */
    private var armed = false

    val active: Boolean get() = target != null

    /** How far a player may be to be listed and watched: your render distance, in blocks. */
    private fun range(): Double {
        val chunks = Minecraft.getInstance().options.getEffectiveRenderDistance()

        return (chunks * 16).toDouble()
    }

    /** The names of the players close enough to watch, nearest first. */
    fun nearbyNames(): List<String> {
        val minecraft = Minecraft.getInstance()
        val me = minecraft.player ?: return emptyList()
        val level = minecraft.level ?: return emptyList()
        val range = range()

        return level.players()
            .filter { it !== me && it.distanceTo(me) <= range }
            .sortedBy { it.distanceTo(me) }
            .map { it.gameProfile.name }
    }

    /** Starts watching [name]. The returned text goes to the chat. */
    fun start(name: String): String {
        val minecraft = Minecraft.getInstance()
        val me = minecraft.player ?: return "You are not in a world."
        val level = minecraft.level ?: return "You are not in a world."

        val player = level.players()
            .firstOrNull { it !== me && it.gameProfile.name.equals(name, ignoreCase = true) }
            ?: return "$name is not in your render distance."

        if (player.distanceTo(me) > range()) {
            return "$name is not in your render distance."
        }

        if (target === player) {
            return "You already watch $name."
        }

        if (target == null) {
            savedCameraType = minecraft.options.cameraType
        }

        target = player
        armed = false
        aimFrom(me, player)

        // Third person takes the held item away and shows bodies instead of the inside of a head.
        minecraft.options.cameraType = CameraType.THIRD_PERSON_BACK

        return "Watching ${player.gameProfile.name}. Move the mouse to look around, .spec stop to stop."
    }

    /** Stops watching. Returns the name that was watched, or null when nothing was watched. */
    fun stop(): String? {
        val name = target?.gameProfile?.name

        target = null
        savedCameraType?.let { type ->
            savedCameraType = null
            val minecraft = Minecraft.getInstance()
            if (minecraft.options.cameraType != type) {
                minecraft.options.cameraType = type
            }
        }

        return name
    }

    /**
     * Turns the camera by the mouse movement the game collected this frame. Your own head does not
     * move, so other players never see it turn.
     */
    fun turn(dx: Double, dy: Double) {
        if (target == null) {
            return
        }

        val options = Minecraft.getInstance().options

        val sensitivity = options.sensitivity().get() * 0.6 + 0.2
        // The same scale the game uses on a turn of the mouse, so the feel matches your setting.
        val factor = sensitivity * sensitivity * sensitivity * 8.0 * 0.15

        yaw += ((if (options.invertMouseX().get()) -dx else dx) * factor).toFloat()
        pitch += ((if (options.invertMouseY().get()) -dy else dy) * factor).toFloat()
        pitch = pitch.coerceIn(-90f, 90f)
    }

    /**
     * Where the camera goes this frame, as x, y, z, yaw and pitch in [out]. Called on the render
     * thread, so it only reads state and stops the watch when the player is gone or a player is
     * close. False means the normal camera stays.
     */
    fun moveCamera(partialTicks: Float, out: DoubleArray): Boolean {
        val minecraft = Minecraft.getInstance()
        val me = minecraft.player ?: return stopQuietly()
        val watched = target ?: return false
        val level = minecraft.level ?: return stopQuietly()

        if (watched.isRemoved || watched.level() !== level) {
            stop()?.let { chat(warn("$it left, so spectating stopped.")) }
            return false
        }

        closePlayer(watched, me, level)?.let { close ->
            stop()
            chat(warn("${close.gameProfile.name} came close to you, so spectating stopped."))
            return false
        }

        place(watched, partialTicks, out)

        // Walking away from the watch hands the view to FreeCam, which can be moved freely.
        if (!armed) {
            armed = !moving(minecraft)
        } else if (moving(minecraft)) {
            stop()
            handOverToFreeCam(out)
            chat(warn("You moved, so spectating stopped and FreeCam is on."))
            return false
        }

        return true
    }

    /** Fills [out] with where the camera goes for the watched player this frame. */
    private fun place(watched: AbstractClientPlayer, partialTicks: Float, out: DoubleArray) {
        val eye = watched.getEyePosition(partialTicks)

        // The direction the camera looks in, the usual Minecraft yaw and pitch to a unit vector.
        val yawRadians = Math.toRadians(yaw.toDouble())
        val pitchRadians = Math.toRadians(pitch.toDouble())
        val lookX = -sin(yawRadians) * cos(pitchRadians)
        val lookY = -sin(pitchRadians)
        val lookZ = cos(yawRadians) * cos(pitchRadians)

        out[0] = eye.x - lookX * DISTANCE
        out[1] = eye.y - lookY * DISTANCE
        out[2] = eye.z - lookZ * DISTANCE
        out[3] = yaw.toDouble()
        out[4] = pitch.toDouble()
    }

    /**
     * Turns FreeCam on where the spectate camera is, so the view does not jump back to your own
     * body.
     *
     * FreeCam draws its camera from its own state, and it only uses that state once the state is
     * marked ready. The state is filled in after the module is on, and marked ready here, so the
     * first frame already shows the spectate place. Each value is set twice: the first set keeps
     * the old place for the smooth move between frames, the second makes both ends the same, so
     * there is no slide from your body.
     */
    private fun handOverToFreeCam(camera: DoubleArray) {
        val state = ModuleFreeCam.PositionState
        val place = Vec3(camera[0], camera[1], camera[2])
        val rotation = Rotation(camera[3].toFloat(), camera[4].toFloat())

        ModuleFreeCam.enabled = true

        state.available = true
        state.set(place)
        state.set(place)
        state.set(rotation)
        state.set(rotation)
    }

    /** A player close enough to make the watch stop, or null when the setting is off. */
    private fun closePlayer(
        watched: AbstractClientPlayer,
        me: LocalPlayer,
        level: net.minecraft.client.multiplayer.ClientLevel,
    ): AbstractClientPlayer? {
        if (!SpectateSettings.stopNear) {
            return null
        }

        return level.players().firstOrNull {
            it !== me && it !== watched && it.distanceTo(me) <= SpectateSettings.CLOSE_RANGE
        }
    }

    /** True while a movement key is held. */
    private fun moving(minecraft: Minecraft): Boolean {
        val keys = minecraft.options

        return keys.keyUp.isDown || keys.keyDown.isDown || keys.keyLeft.isDown || keys.keyRight.isDown
    }

    /** Points the camera from your eyes at the player, so the watch starts with them in view. */
    private fun aimFrom(me: LocalPlayer, player: AbstractClientPlayer) {
        val mine = me.getEyePosition()
        val theirs = player.getEyePosition()

        val dx = theirs.x - mine.x
        val dy = theirs.y - mine.y
        val dz = theirs.z - mine.z
        val flat = sqrt(dx * dx + dz * dz)

        yaw = Math.toDegrees(atan2(-dx, dz)).toFloat()
        pitch = Math.toDegrees(-atan2(dy, flat)).toFloat()
    }

    /** Stops without a message, for a world that is already gone. */
    private fun stopQuietly(): Boolean {
        stop()
        return false
    }

    private fun warn(text: String): Component =
        Component.literal(text).withStyle(ChatFormatting.GRAY)

}
