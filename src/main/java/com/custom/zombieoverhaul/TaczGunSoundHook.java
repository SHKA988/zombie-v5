package com.custom.zombieoverhaul;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.ModList;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.Locale;

public class TaczGunSoundHook {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TAG_LAST_SHOT_ALERT = "zombieoverhaul_last_shot_alert";

    private static final double LOUD_SHOT_RADIUS = 48.0D;
    private static final double SILENCED_SHOT_RADIUS = 22.0D;
    private static final long ALERT_COOLDOWN_TICKS = 10L;

    private static Method mGetLogicalSide;
    private static Method mGetShooter;
    private static Method mGetGunItemStack;
    private static Method mGetIGunOrNull;
    private static Method mGetAttachmentId;
    private static Object muzzleAttachmentType;

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void tryRegister() {
        if (!ModList.get().isLoaded("tacz")) {
            LOGGER.info("TaCZ not detected, skipping gunshot crowd aggro hook.");
            return;
        }

        try {
            Class<? extends Event> gunFireEventClass =
                    (Class<? extends Event>) Class.forName("com.tacz.guns.api.event.common.GunFireEvent");
            mGetLogicalSide = gunFireEventClass.getMethod("getLogicalSide");
            mGetShooter = gunFireEventClass.getMethod("getShooter");
            mGetGunItemStack = gunFireEventClass.getMethod("getGunItemStack");

            try {
                Class<?> iGunClass = Class.forName("com.tacz.guns.api.item.IGun");
                Class<?> attachmentTypeClass = Class.forName("com.tacz.guns.api.item.attachment.AttachmentType");
                mGetIGunOrNull = iGunClass.getMethod("getIGunOrNull", ItemStack.class);
                mGetAttachmentId = iGunClass.getMethod("getAttachmentId", ItemStack.class, attachmentTypeClass);
                muzzleAttachmentType = Enum.valueOf((Class<Enum>) attachmentTypeClass, "MUZZLE");
            } catch (Throwable ignored) {
                // Silencer detection optional if TaCZ API changes
            }

            MinecraftForge.EVENT_BUS.addListener(
                    EventPriority.NORMAL,
                    false,
                    gunFireEventClass,
                    TaczGunSoundHook::onGunFire
            );
            LOGGER.info("TaCZ gunshot sound hook registered (radius 48 / 22 silenced, no wallhack).");
        } catch (Throwable t) {
            LOGGER.error("Failed to hook TaCZ GunFireEvent", t);
        }
    }

    private static void onGunFire(Event event) {
        if (event.isCanceled()) {
            return;
        }
        try {
            Object side = mGetLogicalSide.invoke(event);
            if (side != LogicalSide.SERVER) {
                return;
            }

            LivingEntity shooter = (LivingEntity) mGetShooter.invoke(event);
            if (shooter == null || !shooter.isAlive() || shooter instanceof Zombie) {
                return;
            }
            if (shooter instanceof Player player && (player.isCreative() || player.isSpectator())) {
                return;
            }

            Level level = shooter.level();
            if (!(level instanceof ServerLevel serverLevel)) {
                return;
            }

            long now = serverLevel.getGameTime();
            long lastAlert = shooter.getPersistentData().getLong(TAG_LAST_SHOT_ALERT);
            if (now - lastAlert < ALERT_COOLDOWN_TICKS) {
                return;
            }
            shooter.getPersistentData().putLong(TAG_LAST_SHOT_ALERT, now);

            ItemStack gunStack = (ItemStack) mGetGunItemStack.invoke(event);
            double radius = hasSilencer(gunStack) ? SILENCED_SHOT_RADIUS : LOUD_SHOT_RADIUS;

            // Alert zombies by sound location (does not grant X-ray through walls)
            ZombieSensoryHandler.alertZombiesBySound(serverLevel, shooter, shooter.position(), radius);
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasSilencer(ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()
                || mGetIGunOrNull == null
                || mGetAttachmentId == null
                || muzzleAttachmentType == null) {
            return false;
        }
        try {
            Object iGun = mGetIGunOrNull.invoke(null, gunStack);
            if (iGun == null) {
                return false;
            }
            ResourceLocation attachmentId = (ResourceLocation) mGetAttachmentId.invoke(iGun, gunStack, muzzleAttachmentType);
            if (attachmentId == null) {
                return false;
            }
            String path = attachmentId.getPath().toLowerCase(Locale.ROOT);
            return path.contains("silencer") || path.contains("suppressor") || path.contains("quiet");
        } catch (Throwable ignored) {
            return false;
        }
    }
}
