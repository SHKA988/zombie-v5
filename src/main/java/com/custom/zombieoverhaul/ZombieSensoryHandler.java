package com.custom.zombieoverhaul;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.ArrayList;
import java.util.List;

public class ZombieSensoryHandler {
    private static final String TAG_LAST_STIMULUS = "zombieoverhaul_last_stimulus";

    // 12 seconds (240 ticks) out of sight and quiet -> lose target and wander away
    private static final long FORGET_TICKS = 240L;

    // Hearing radii for player movement & block breaking
    private static final double SPRINT_HEAR_RADIUS = 14.0D;
    private static final double WALK_HEAR_RADIUS = 4.5D;
    private static final double BLOCK_BREAK_HEAR_RADIUS = 16.0D;

    public static void configureZombieTargeting(Zombie zombie) {
        List<Goal> toRemove = new ArrayList<>();
        for (WrappedGoal wrapped : zombie.targetSelector.getAvailableGoals()) {
            Goal goal = wrapped.getGoal();
            if (goal instanceof ZombieOverhaulMod.ZombieAttackAnimalGoal) {
                continue;
            }
            if (goal instanceof NearestAttackableTargetGoal<?> || goal instanceof HurtByTargetGoal) {
                toRemove.add(goal);
            }
        }
        for (Goal goal : toRemove) {
            zombie.targetSelector.removeGoal(goal);
        }

        // Retaliate if directly hit, WITHOUT telepathically alerting nearby zombies through walls
        zombie.targetSelector.addGoal(1, new HurtByTargetGoal(zombie));

        // Strict line-of-sight player targeting (mustSee = true + explicit hasLineOfSight raycast)
        zombie.targetSelector.addGoal(2, new StrictSightPlayerTargetGoal(zombie));
    }

    @SubscribeEvent
    public void onChangeTarget(LivingChangeTargetEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof Zombie zombie)) {
            return;
        }
        if (zombie.getType() == EntityType.ZOMBIFIED_PIGLIN) {
            return;
        }
        if (!(event.getNewTarget() instanceof Player player)) {
            return;
        }

        // Allow acquiring a player target ONLY via direct line of sight or immediate melee retaliation
        boolean directHitRecently = zombie.getLastHurtByMob() == player
                && (zombie.tickCount - zombie.getLastHurtByMobTimestamp()) <= 20;

        if (!zombie.hasLineOfSight(player) && !directHitRecently) {
            event.setCanceled(true);
            return;
        }

        zombie.getPersistentData().putLong(TAG_LAST_STIMULUS, zombie.level().getGameTime());
    }

    @SubscribeEvent
    public void onZombieTick(LivingEvent.LivingTickEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof Zombie zombie)) {
            return;
        }
        if (zombie.getType() == EntityType.ZOMBIFIED_PIGLIN) {
            return;
        }
        // Check every 5 ticks for good server performance
        if (zombie.tickCount % 5 != 0) {
            return;
        }

        LivingEntity currentTarget = zombie.getTarget();
        if (!(currentTarget instanceof Player player)) {
            return;
        }

        if (!player.isAlive() || player.isCreative() || player.isSpectator()) {
            forgetTarget(zombie);
            return;
        }

        long now = zombie.level().getGameTime();
        CompoundTag data = zombie.getPersistentData();

        boolean canSee = zombie.hasLineOfSight(player);
        boolean canHear = isPlayerAudible(zombie, player);

        if (canSee || canHear) {
            data.putLong(TAG_LAST_STIMULUS, now);
            return;
        }

        long lastStimulus = data.getLong(TAG_LAST_STIMULUS);
        if (lastStimulus <= 0L) {
            data.putLong(TAG_LAST_STIMULUS, now);
            return;
        }

        // Player has been hidden and quiet for too long -> lose target and walk away
        if (now - lastStimulus >= FORGET_TICKS) {
            forgetTarget(zombie);
        }
    }

    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }
        Player player = event.getPlayer();
        if (player == null || player.isCreative() || player.isSpectator()) {
            return;
        }
        alertZombiesBySound(serverLevel, player, Vec3.atCenterOf(event.getPos()), BLOCK_BREAK_HEAR_RADIUS);
    }

    private static boolean isPlayerAudible(Zombie zombie, Player player) {
        // Sneaking / crouching keeps the player silent
        if (player.isShiftKeyDown()) {
            return false;
        }
        // Standing still is silent
        double horizSpeedSqr = player.getDeltaMovement().horizontalDistanceSqr();
        if (horizSpeedSqr <= 0.0025D) {
            return false;
        }
        double radius = player.isSprinting() ? SPRINT_HEAR_RADIUS : WALK_HEAR_RADIUS;
        return zombie.distanceToSqr(player) <= radius * radius;
    }

    private static void forgetTarget(Zombie zombie) {
        zombie.setTarget(null);
        zombie.setLastHurtByMob(null);
        zombie.getPersistentData().remove(TAG_LAST_STIMULUS);
        zombie.getNavigation().stop();

        // Pick a nearby wander point so the zombie visibly turns and leaves
        Vec3 wanderPos = DefaultRandomPos.getPos(zombie, 12, 5);
        if (wanderPos != null) {
            zombie.getNavigation().moveTo(wanderPos.x, wanderPos.y, wanderPos.z, 0.9D);
        }
    }

    /**
     * Alerts nearby zombies to a sound position WITHOUT granting wallhack vision.
     * - If the zombie has direct line of sight to the source entity, it locks onto them.
     * - If behind a wall, it does NOT acquire X-ray target; instead it navigates toward the sound coordinates
     *   (and resets its forget timer if it was already hunting that entity).
     */
    public static void alertZombiesBySound(ServerLevel level, LivingEntity source, Vec3 soundPos, double radius) {
        double radiusSqr = radius * radius;
        AABB box = new AABB(soundPos, soundPos).inflate(radius);
        List<Zombie> zombies = level.getEntitiesOfClass(Zombie.class, box);
        long now = level.getGameTime();

        for (Zombie zombie : zombies) {
            if (!zombie.isAlive() || zombie.getType() == EntityType.ZOMBIFIED_PIGLIN) {
                continue;
            }
            if (zombie.distanceToSqr(soundPos) > radiusSqr) {
                continue;
            }

            boolean canSeeSource = source != null && source.isAlive() && zombie.hasLineOfSight(source);
            LivingEntity currentTarget = zombie.getTarget();

            if (canSeeSource) {
                if (currentTarget == null || !currentTarget.isAlive() || currentTarget == source) {
                    zombie.setTarget(source);
                } else {
                    double curDistSqr = zombie.distanceToSqr(currentTarget);
                    double newDistSqr = zombie.distanceToSqr(source);
                    if (curDistSqr > 36.0D && newDistSqr < curDistSqr) {
                        zombie.setTarget(source);
                    }
                }
                zombie.getPersistentData().putLong(TAG_LAST_STIMULUS, now);
                zombie.getNavigation().moveTo(source, 1.15D);
            } else {
                // Behind walls: keep alert if already hunting this source, otherwise investigate sound coordinates
                if (currentTarget != null && currentTarget == source) {
                    zombie.getPersistentData().putLong(TAG_LAST_STIMULUS, now);
                }
                if (currentTarget == null || !zombie.hasLineOfSight(currentTarget)) {
                    zombie.getNavigation().moveTo(soundPos.x, soundPos.y, soundPos.z, 1.15D);
                }
            }
        }
    }

    public static class StrictSightPlayerTargetGoal extends NearestAttackableTargetGoal<Player> {
        public StrictSightPlayerTargetGoal(Zombie zombie) {
            super(zombie, Player.class, 10, true, false, zombie::hasLineOfSight);
        }
    }
}
