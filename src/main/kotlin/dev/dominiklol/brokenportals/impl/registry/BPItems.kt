package dev.dominiklol.brokenportals.impl.registry

import dev.dominiklol.brokenportals.impl.ForceRuntimeInit
import dev.dominiklol.brokenportals.impl.item.ActionBuilderItem
import dev.dominiklol.brokenportals.impl.item.LinkerItem
import dev.dominiklol.brokenportals.impl.item.PortalMaskItem
import dev.dominiklol.brokenportals.impl.item.LongFallBootsItem
import dev.dominiklol.brokenportals.impl.item.PortalGunItem
import net.minecraft.world.item.ArmorItem.Type
import net.minecraft.world.item.ArmorMaterials
import net.minecraft.world.item.Rarity

@ForceRuntimeInit
object BPItems {
    @JvmField
    val LINKER = BPReg.item("portal_linker", ::LinkerItem) {
        lang = "Portal Builder"
        props {
            stacksTo(1)
        }

        model {
            handheldItem(item)
        }
    }

    @JvmField
    val MASK_TOOL = BPReg.item("portal_mask", ::PortalMaskItem) {
        lang = "Portal Mask Tool"
        props {
            stacksTo(1)
        }

        model {
            handheldItem(item)
        }
    }

    @JvmField
    val ACTION_BUILDER = BPReg.item("action_builder", ::ActionBuilderItem) {
        lang = "Action Builder"
        props {
            stacksTo(1)
        }

        model {
            handheldItem(item)
        }
    }

    @JvmField
    val PORTAL_GUN = BPReg.item("portal_gun", ::PortalGunItem) {
        lang = "Aperture Science Handheld Portal Device"

        props {
            stacksTo(1)
            rarity(Rarity.EPIC)
            fireResistant()
        }
    }

    @JvmField
    val LONG_FALL_BOOTS = BPReg.armorItem("long_fall_boots", ArmorMaterials.IRON, Type.BOOTS, ::LongFallBootsItem) {
        lang = "Aperture Science Long Fall Boots"

        props {
            stacksTo(1)
            rarity(Rarity.EPIC)
            fireResistant()
        }

        model {
            basicItem(item)
        }
    }
}