package wrench.wssfl.modules

import com.mojang.blaze3d.platform.InputConstants
import net.ccbluex.liquidbounce.config.types.list.Tagged
import net.ccbluex.liquidbounce.event.events.KeyboardKeyEvent
import net.ccbluex.liquidbounce.event.sequenceHandler
import net.ccbluex.liquidbounce.event.waitMillis
import net.ccbluex.liquidbounce.features.module.ClientModule
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.network.protocol.game.ServerboundPunchPacket
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket
import net.minecraft.world.entity.player.Input
import wrench.wssfl.WrenchCategories
import kotlin.random.Random

/**
 * Presses a key, the server gets spammed with packets.
 *
 * [Payload] decides what is sent: a single packet type, or a random mix of movement packets.
 * [amount] and [delay] control how many and how fast.
 */
object ModulePacketBurst : ClientModule("PacketBurst", WrenchCategories.BULLSHIT) {

    private enum class Payload(override val tag: String, val movement: Boolean) : Tagged {
        RANDOM_MOVEMENT("RandomMovement", true),
        POSITION("Position", true),
        ROTATION("Rotation", true),
        POSITION_LOOK("PositionLook", true),
        GROUND("Ground", true),
        SWING("Swing", false),
        HOTBAR("HotbarSlot", false),
        INPUT("PlayerInput", false),
        SPRINT("SprintToggle", false),
    }

    private val trigger by key("Trigger", InputConstants.KEY_G)
    private val payload by enumChoice("Payload", Payload.RANDOM_MOVEMENT)
    private val amount by int("Amount", 25, 1..200, "packets")
    private val delay by int("Delay", 25, 0..1000, "ms")
    private val radius by float("Radius", 1f, 0f..8f, "blocks")
        .visibleWhen { payload.movement }

    /**
     * Sends the whole burst, one packet every [delay] milliseconds.
     */
    @Suppress("unused")
    private val keyHandler = sequenceHandler<KeyboardKeyEvent> { event ->
        // Only while playing, not while a screen (chat, inventory, ClickGUI, ...) is open.
        if (!event.isPressed || event.screen != null || event.key != trigger) {
            return@sequenceHandler
        }

        repeat(amount) {
            network.send(buildPacket())

            if (delay > 0) {
                waitMillis(delay)
            }
        }
    }

    private fun buildPacket(): Packet<*> {
        val onGround = player.onGround()
        val x = player.x + jitter(radius.toDouble())
        val y = player.y + jitter(radius.toDouble())
        val z = player.z + jitter(radius.toDouble())
        val yaw = player.yRot + Random.nextFloat() * 30f - 15f
        val pitch = player.xRot + Random.nextFloat() * 20f - 10f

        return when (payload) {
            Payload.RANDOM_MOVEMENT -> when (Random.nextInt(4)) {
                0 -> ServerboundMovePlayerPacket.Pos(x, y, z, onGround, false)
                1 -> ServerboundMovePlayerPacket.Rot(yaw, pitch, onGround, false)
                2 -> ServerboundMovePlayerPacket.PosRot(x, y, z, yaw, pitch, onGround, false)
                else -> ServerboundMovePlayerPacket.StatusOnly(onGround, false)
            }

            Payload.POSITION -> ServerboundMovePlayerPacket.Pos(x, y, z, onGround, false)
            Payload.ROTATION -> ServerboundMovePlayerPacket.Rot(yaw, pitch, onGround, false)
            Payload.POSITION_LOOK -> ServerboundMovePlayerPacket.PosRot(x, y, z, yaw, pitch, onGround, false)
            Payload.GROUND -> ServerboundMovePlayerPacket.StatusOnly(Random.nextBoolean(), false)
            Payload.SWING -> ServerboundPunchPacket()
            Payload.HOTBAR -> ServerboundSetCarriedItemPacket(Random.nextInt(9))
            Payload.INPUT -> ServerboundPlayerInputPacket(
                Input(
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                    Random.nextBoolean(),
                ),
            )

            Payload.SPRINT -> ServerboundPlayerCommandPacket(
                player,
                if (Random.nextBoolean()) {
                    ServerboundPlayerCommandPacket.Action.START_SPRINTING
                } else {
                    ServerboundPlayerCommandPacket.Action.STOP_SPRINTING
                },
            )
        }
    }

    private fun jitter(range: Double): Double = (Random.nextDouble() * 2.0 - 1.0) * range

}
