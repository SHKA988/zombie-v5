package com.custom.zombieoverhaul;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

public class ZombieClimbLadderGoal extends Goal {
    private static final int LADDER_SEARCH_RADIUS = 7;

    private final Zombie zombie;
    private int scanCooldown = 0;

    public ZombieClimbLadderGoal(Zombie zombie) {
        this.zombie = zombie;
    }

    @Override
    public boolean canUse() {
        if (this.zombie.onClimbable()) {
            return true;
        }
        LivingEntity target = this.zombie.getTarget();
        return target != null && target.isAlive() && target.getY() > this.zombie.getY() + 1.3D;
    }

    @Override
    public boolean canContinueToUse() {
        return this.canUse();
    }

    @Override
    public void tick() {
        LivingEntity target = this.zombie.getTarget();
        double desiredY = this.zombie.getY();
        boolean hasDesiredY = false;

        if (target != null && target.isAlive()) {
            desiredY = target.getY();
            hasDesiredY = true;
        } else {
            Path path = this.zombie.getNavigation().getPath();
            if (path != null && !path.isDone()) {
                desiredY = path.getNextNodePos().getY();
                hasDesiredY = true;
            }
        }

        if (this.zombie.onClimbable()) {
            this.zombie.fallDistance = 0.0F;
            Vec3 motion = this.zombie.getDeltaMovement();

            if (!hasDesiredY || desiredY > this.zombie.getY() + 0.25D) {
                Level level = this.zombie.level();
                BlockPos pos = this.zombie.blockPosition();
                boolean ladderAbove = level.getBlockState(pos.above()).is(BlockTags.CLIMBABLE);

                double pushX = motion.x * 0.45D;
                double pushZ = motion.z * 0.45D;

                if (!ladderAbove) {
                    // Reaching the top of the ladder: step cleanly onto the upper ledge
                    Vec3 dir = null;
                    if (target != null && target.isAlive()) {
                        Vec3 toTarget = new Vec3(
                                target.getX() - this.zombie.getX(),
                                0.0D,
                                target.getZ() - this.zombie.getZ()
                        );
                        if (toTarget.lengthSqr() > 1.0E-4D) {
                            dir = toTarget.normalize();
                        }
                    }
                    if (dir == null) {
                        Vec3 look = this.zombie.getLookAngle();
                        Vec3 flat = new Vec3(look.x, 0.0D, look.z);
                        if (flat.lengthSqr() > 1.0E-4D) {
                            dir = flat.normalize();
                        }
                    }
                    if (dir != null) {
                        pushX = dir.x * 0.25D;
                        pushZ = dir.z * 0.25D;
                    }
                    this.zombie.setDeltaMovement(pushX, 0.30D, pushZ);
                } else {
                    // Steady upward climb
                    this.zombie.setDeltaMovement(pushX, 0.22D, pushZ);
                }
            } else if (desiredY < this.zombie.getY() - 1.0D) {
                // Controlled descent if target is below
                this.zombie.setDeltaMovement(motion.x * 0.5D, -0.15D, motion.z * 0.5D);
            }
            return;
        }

        // Not on a ladder yet, but target is higher -> search for nearby ladder and move to it
        if (target != null && target.isAlive() && target.getY() > this.zombie.getY() + 1.3D) {
            if (this.scanCooldown > 0) {
                this.scanCooldown--;
                return;
            }
            this.scanCooldown = 18;

            BlockPos ladderPos = findNearestLadder(this.zombie.level(), this.zombie.blockPosition(), LADDER_SEARCH_RADIUS);
            if (ladderPos != null) {
                this.zombie.getNavigation().moveTo(
                        ladderPos.getX() + 0.5D,
                        ladderPos.getY(),
                        ladderPos.getZ() + 0.5D,
                        1.15D
                );
            }
        }
    }

    private static BlockPos findNearestLadder(Level level, BlockPos origin, int radius) {
        BlockPos best = null;
        double bestDistSqr = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos check = origin.offset(dx, dy, dz);
                    if (level.getBlockState(check).is(BlockTags.CLIMBABLE)) {
                        double distSqr = origin.distSqr(check);
                        if (distSqr < bestDistSqr) {
                            bestDistSqr = distSqr;
                            best = check.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }
}
