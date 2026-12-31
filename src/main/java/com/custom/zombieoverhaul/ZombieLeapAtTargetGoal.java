package com.custom.zombieoverhaul;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;

public class ZombieLeapAtTargetGoal extends Goal {
    private static final double MIN_LEAP_DIST_SQR = 6.25D;   // 2.5 blocks
    private static final double MAX_LEAP_DIST_SQR = 144.0D;  // 12 blocks

    private final Zombie zombie;
    private int cooldownTicks = 20;

    public ZombieLeapAtTargetGoal(Zombie zombie) {
        this.zombie = zombie;
        this.setFlags(EnumSet.of(Goal.Flag.JUMP, Goal.Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        if (this.cooldownTicks > 0) {
            this.cooldownTicks--;
            return false;
        }
        if (!this.zombie.onGround() || this.zombie.isInWater()) {
            return false;
        }

        LivingEntity target = this.zombie.getTarget();
        if (target == null || !target.isAlive()) {
            return false;
        }

        double distSqr = this.zombie.distanceToSqr(target);
        if (distSqr < MIN_LEAP_DIST_SQR || distSqr > MAX_LEAP_DIST_SQR) {
            return false;
        }

        return this.zombie.getSensing().hasLineOfSight(target);
    }

    @Override
    public boolean canContinueToUse() {
        return false;
    }

    @Override
    public void start() {
        LivingEntity target = this.zombie.getTarget();
        if (target == null) {
            return;
        }

        Vec3 from = this.zombie.position();
        Vec3 to = target.position();
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double horizDist = Math.sqrt(dx * dx + dz * dz);
        if (horizDist < 0.01D) {
            return;
        }

        // Boosted horizontal & much higher vertical leap (~3.5 to 5+ blocks high)
        double horizSpeed = Math.min(1.15D, 0.56D + horizDist * 0.06D);
        double verticalSpeed = 0.78D + Math.max(0.0D, Math.min(0.32D, dy * 0.10D));

        Vec3 motion = this.zombie.getDeltaMovement();
        this.zombie.setDeltaMovement(
                (dx / horizDist) * horizSpeed + motion.x * 0.2D,
                verticalSpeed,
                (dz / horizDist) * horizSpeed + motion.z * 0.2D
        );
        this.zombie.hasImpulse = true;
        this.zombie.getLookControl().setLookAt(target, 30.0F, 30.0F);
        this.zombie.level().playSound(
                null,
                this.zombie.blockPosition(),
                SoundEvents.ZOMBIE_AMBIENT,
                SoundSource.HOSTILE,
                1.0F,
                1.35F + this.zombie.getRandom().nextFloat() * 0.20F
        );

        this.cooldownTicks = 60 + this.zombie.getRandom().nextInt(25);
    }
}
