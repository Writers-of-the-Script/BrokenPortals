package dev.dominiklol.brokenportals.impl.client.handling

import dev.dominiklol.brokenportals.impl.action.ActionSoundPlayback
import dev.dominiklol.brokenportals.impl.block.PortalControllerBlockEntity
import dev.dominiklol.brokenportals.impl.client.crossdim.ClientDimensions
import net.minecraft.client.Minecraft
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.ResourceKey
import net.minecraft.resources.ResourceLocation
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.RandomSource
import net.minecraft.world.phys.Vec3
import net.thebrokenscript.brokencore.api.media.sound.FancyPositionedSoundInstance
import net.thebrokenscript.brokencore.api.util.Side
import net.thebrokenscript.brokencore.api.util.SideOnly

@Suppress("DEPRECATION")
@SideOnly(Side.CLIENT)
object PortalActionSounds {
    private fun event(id: ResourceLocation): SoundEvent = BuiltInRegistries.SOUND_EVENT
        .getHolder(ResourceKey.create(Registries.SOUND_EVENT, id))
        .map { it.value() }
        .orElseGet { SoundEvent.createVariableRangeEvent(id) }

    fun play(data: ActionSoundPlayback) {
        val mc = Minecraft.getInstance()
        val home = mc.level ?: return
        val id = ResourceLocation.tryParse(data.sound) ?: return
        val dim = ResourceLocation.tryParse(data.dim)?.let { ResourceKey.create(Registries.DIMENSION, it) } ?: return
        if (!data.volume.isFinite() || data.volume <= 0f || !data.pitch.isFinite()) return
        if (mc.soundManager.getSoundEvent(id) == null) return
        val world = if (dim == home.dimension()) null else ClientDimensions.get(dim) ?: return
        val level = world?.level ?: home
        val pos = BlockPos.of(data.pos)
        if (!level.hasChunkAt(pos)) return
        val controller = level.getBlockEntity(pos) as? PortalControllerBlockEntity ?: return
        fun position(): Vec3? {
            if (mc.level !== home || controller.isRemoved || !level.hasChunkAt(pos) ||
                level.getBlockEntity(pos) !== controller) return null
            val center = controller.portalPlane.center
            if (world == null) return center
            if (world.closed || ClientDimensions.get(dim) !== world) return null
            val partner = controller.linkedPos?.takeIf { controller.targetDim == home.dimension() && home.hasChunkAt(it) }
                ?.let { home.getBlockEntity(it) as? PortalControllerBlockEntity }
            if (partner != null && !partner.isRemoved && partner.linkedPos == pos && partner.targetDim == dim && partner.shouldRender) {
                controller.transformTo(partner)?.let { return it.point(center) }
            }
            return world.back?.point(center)
        }
        val initial = position() ?: return
        mc.soundManager.play(PlaneSound(event(id), data.volume.coerceIn(0f, 8f), data.pitch.coerceIn(0.5f, 2f),
            initial, RandomSource.create(data.seed), ::position))
    }

    fun preview(id: ResourceLocation, volume: Float, pitch: Float) {
        Minecraft.getInstance().soundManager.play(PreviewSound(event(id), volume, pitch))
    }

    internal class PlaneSound(event: SoundEvent, volume: Float, pitch: Float, pos: Vec3, random: RandomSource,
                              private val resolve: () -> Vec3?) :
        FancyPositionedSoundInstance(event, SoundSource.BLOCKS, volume, pitch, pos, false, random) {
        @Volatile private var latest = pos
        private var ended = false

        init {
            positionSupplier = { latest }
        }

        override fun tick() {
            if (ended) return
            if (!ClientDimensions.isSwapped) {
                val p = resolve()
                if (p == null) {
                    ended = true
                    return
                }
                latest = p
                x = p.x; y = p.y; z = p.z
            }
            super.tick()
        }

        override fun isStopped(): Boolean = ended || super.isStopped()
    }

    private class PreviewSound(event: SoundEvent, volume: Float, pitch: Float) :
        FancyPositionedSoundInstance(event, SoundSource.MASTER, volume, pitch, Vec3.ZERO, false, RandomSource.create()) {
        init {
            relative = true
            attenuation = SoundInstance.Attenuation.NONE
        }
    }
}
