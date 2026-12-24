package dev.dominiklol.brokenportals.impl.item

import net.minecraft.core.Holder
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.ArmorItem
import net.minecraft.world.item.ArmorMaterial
import net.minecraft.world.item.component.ItemAttributeModifiers
import dev.dominiklol.brokenportals.impl.PortalsMod

class LongFallBootsItem(
    material: Holder<ArmorMaterial>,
    type: Type,
    properties: Properties,
) : ArmorItem(material, type, properties) {
    override fun getDefaultAttributeModifiers(): ItemAttributeModifiers {
        return super.getDefaultAttributeModifiers().withModifierAdded(
            Attributes.SAFE_FALL_DISTANCE,
            AttributeModifier(
                PortalsMod.id("long_fall_boots_sf"),
                999999999999999.9,
                AttributeModifier.Operation.ADD_VALUE
            ),
            EquipmentSlotGroup.FEET
        ).withModifierAdded(
            Attributes.FALL_DAMAGE_MULTIPLIER,
            AttributeModifier(
                PortalsMod.id("long_fall_boots_fd"),
                -100.0,
                AttributeModifier.Operation.ADD_VALUE
            ),
            EquipmentSlotGroup.FEET
        )
    }
}