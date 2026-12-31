package com.custom.zombieoverhaul;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Mod(ZombieOverhaulMod.MOD_ID)
public class ZombieOverhaulMod {
    public static final String MOD_ID = "zombieoverhaul";

    public static final String TAG_ROLE = "zombieoverhaul_role";
    private static final String TAG_HP_INIT = "zombieoverhaul_hp_init";
    private static final String TAG_GEAR_INIT = "zombieoverhaul_gear_init";
    private static final String TAG_NO_ARMOR_V2 = "zombieoverhaul_no_armor_v2";

    public static final String ROLE_NORMAL = "normal";
    public static final String ROLE_RUNNER = "runner";
    public static final String ROLE_LEAPER = "leaper";
    public static final String ROLE_JUGGERNAUT = "juggernaut";

    private static final float JUGGERNAUT_CHANCE = 0.10F;
    private static final float RUNNER_CHANCE = 0.20F;
    private static final float LEAPER_CHANCE = 0.15F;

    private static final double NORMAL_MAX_HEALTH = 36.0D;
    private static final double RUNNER_MAX_HEALTH = 36.0D;
    private static final double LEAPER_MAX_HEALTH = 36.0D;
    private static final double JUGGERNAUT_MAX_HEALTH = 64.0D;

    // Juggernaut keeps full iron helm + chestplate protection (8) + natural armor (8) = 16 hidden armor
    private static final double JUGGERNAUT_HIDDEN_ARMOR = 16.0D;

    private static final double RUNNER_SPEED = 0.38D;
    private static final double LEAPER_SPEED = 0.28D;
    private static final double TARGET_FOLLOW_RANGE = 48.0D;

    private static final UUID ZOMBIE_DAMAGE_UUID = UUID.fromString("a7b8c9d0-1234-4567-89ab-cdef01234567");
    private static final UUID ZOMBIE_HEALTH_UUID = UUID.fromString("b8c9d0e1-2345-5678-9abc-def012345678");
    private static final UUID ZOMBIE_FOLLOW_UUID = UUID.fromString("c9d0e1f2-3456-4789-abcd-ef0123456701");
    private static final UUID ZOMBIE_SPEED_UUID = UUID.fromString("d0e1f2a3-4567-489a-bcde-f01234567802");
    private static final UUID ZOMBIE_KB_RES_UUID = UUID.fromString("e1f2a3b4-5678-49ab-cdef-012345678903");
    private static final UUID ZOMBIE_ARMOR_UUID = UUID.fromString("f2a3b4c5-6789-4abc-def0-123456789004");

    private static final Set<EntityType<?>> REPLACED_MOBS = Set.of(
            EntityType.SKELETON,
            EntityType.CREEPER,
            EntityType.SPIDER,
            EntityType.WITCH
    );

    public ZombieOverhaulMod() {
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.register(new ZombieSensoryHandler());
        TaczGunSoundHook.tryRegister();
    }

    @SubscribeEvent
    public void onPositionCheck(MobSpawnEvent.PositionCheck event) {
        EntityType<?> type = event.getEntity().getType();
        if (type == EntityType.ENDERMAN || type == EntityType.PHANTOM) {
            event.setResult(Event.Result.DENY);
        }
    }

    @SubscribeEvent
    public void onFinalizeSpawn(MobSpawnEvent.FinalizeSpawn event) {
        Mob mob = event.getEntity();
        EntityType<?> type = mob.getType();

        // Disable Phantom and Enderman spawns completely
        if (type == EntityType.PHANTOM || type == EntityType.ENDERMAN) {
            event.setSpawnCancelled(true);
            return;
        }

        // Replace skeletons, spiders, witches, creepers with zombies
        if (REPLACED_MOBS.contains(type)
                && event.getSpawnType() == MobSpawnType.NATURAL
                && event.getLevel() instanceof ServerLevel serverLevel) {
            event.setSpawnCancelled(true);
            spawnZombieAt(serverLevel, mob.getX(), mob.getY(), mob.getZ(), mob.getYRot(), mob.getXRot());
            return;
        }

        // Strip vanilla armor on newly spawned zombies so player cannot tell roles apart
        if (mob instanceof Zombie zombie && type != EntityType.ZOMBIFIED_PIGLIN) {
            stripVisibleArmor(zombie);
        }
    }

    @SubscribeEvent
    public void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }

        Entity entity = event.getEntity();

        // Block any Enderman attempting to spawn into the world
        if (entity.getType() == EntityType.ENDERMAN && !event.loadedFromDisk()) {
            event.setCanceled(true);
            return;
        }

        // Animals flee from zombies
        if (entity instanceof Animal animal) {
            addAnimalFleeGoal(animal);
            return;
        }

        if (!(entity instanceof Zombie zombie)) {
            return;
        }
        if (zombie.getType() == EntityType.ZOMBIFIED_PIGLIN) {
            return;
        }

        CompoundTag data = zombie.getPersistentData();
        String role = data.getString(TAG_ROLE);
        if (role.isEmpty()) {
            float roll = zombie.getRandom().nextFloat();
            if (roll < JUGGERNAUT_CHANCE) {
                role = ROLE_JUGGERNAUT;
            } else if (roll < JUGGERNAUT_CHANCE + RUNNER_CHANCE) {
                role = ROLE_RUNNER;
            } else if (roll < JUGGERNAUT_CHANCE + RUNNER_CHANCE + LEAPER_CHANCE) {
                role = ROLE_LEAPER;
            } else {
                role = ROLE_NORMAL;
            }
            data.putString(TAG_ROLE, role);
        }

        // Strip visual armor once so all zombies (normal & special) look identical
        if (!data.getBoolean(TAG_GEAR_INIT) || !data.getBoolean(TAG_NO_ARMOR_V2)) {
            data.putBoolean(TAG_GEAR_INIT, true);
            data.putBoolean(TAG_NO_ARMOR_V2, true);
            stripVisibleArmor(zombie);
        }

        // x1.4 Damage Boost
        AttributeInstance damageAttr = zombie.getAttribute(Attributes.ATTACK_DAMAGE);
        if (damageAttr != null && damageAttr.getModifier(ZOMBIE_DAMAGE_UUID) == null) {
            damageAttr.addPermanentModifier(new AttributeModifier(
                    ZOMBIE_DAMAGE_UUID,
                    "Zombie x1.4 Damage Boost",
                    0.4D,
                    AttributeModifier.Operation.MULTIPLY_TOTAL
            ));
        }

        // 48-block Follow Range
        AttributeInstance followAttr = zombie.getAttribute(Attributes.FOLLOW_RANGE);
        if (followAttr != null && followAttr.getModifier(ZOMBIE_FOLLOW_UUID) == null) {
            double delta = TARGET_FOLLOW_RANGE - followAttr.getValue();
            if (Math.abs(delta) > 0.01D) {
                followAttr.addPermanentModifier(new AttributeModifier(
                        ZOMBIE_FOLLOW_UUID,
                        "Zombie 48 Follow Range",
                        delta,
                        AttributeModifier.Operation.ADDITION
                ));
            }
        }

        boolean isJuggernaut = ROLE_JUGGERNAUT.equals(role);
        boolean isLeaper = ROLE_LEAPER.equals(role);
        double targetHealth;

        if (isJuggernaut) {
            targetHealth = JUGGERNAUT_MAX_HEALTH;

            AttributeInstance kbAttr = zombie.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (kbAttr != null && kbAttr.getModifier(ZOMBIE_KB_RES_UUID) == null) {
                double kbDelta = Math.max(0.0D, 1.0D - kbAttr.getValue());
                kbAttr.addPermanentModifier(new AttributeModifier(
                        ZOMBIE_KB_RES_UUID,
                        "Juggernaut Knockback Resistance",
                        kbDelta,
                        AttributeModifier.Operation.ADDITION
                ));
            }

            // Hidden armor replaces visual iron helmet + chestplate
            AttributeInstance armorAttr = zombie.getAttribute(Attributes.ARMOR);
            if (armorAttr != null) {
                AttributeModifier existing = armorAttr.getModifier(ZOMBIE_ARMOR_UUID);
                if (existing == null || existing.getAmount() < JUGGERNAUT_HIDDEN_ARMOR) {
                    if (existing != null) {
                        armorAttr.removeModifier(ZOMBIE_ARMOR_UUID);
                    }
                    armorAttr.addPermanentModifier(new AttributeModifier(
                            ZOMBIE_ARMOR_UUID,
                            "Juggernaut Hidden Armor",
                            JUGGERNAUT_HIDDEN_ARMOR,
                            AttributeModifier.Operation.ADDITION
                    ));
                }
            }
        } else if (ROLE_RUNNER.equals(role)) {
            targetHealth = RUNNER_MAX_HEALTH;
            applySpeedTarget(zombie, RUNNER_SPEED, "Runner Speed 0.38");
        } else if (isLeaper) {
            targetHealth = LEAPER_MAX_HEALTH;
            applySpeedTarget(zombie, LEAPER_SPEED, "Leaper Speed 0.28");
        } else {
            targetHealth = NORMAL_MAX_HEALTH;
        }

        AttributeInstance hpAttr = zombie.getAttribute(Attributes.MAX_HEALTH);
        if (hpAttr != null && hpAttr.getModifier(ZOMBIE_HEALTH_UUID) == null) {
            double hpDelta = targetHealth - hpAttr.getValue();
            if (Math.abs(hpDelta) > 0.01D) {
                hpAttr.addPermanentModifier(new AttributeModifier(
                        ZOMBIE_HEALTH_UUID,
                        "Zombie Role Health",
                        hpDelta,
                        AttributeModifier.Operation.ADDITION
                ));
            }
        }

        if (!data.getBoolean(TAG_HP_INIT)) {
            data.putBoolean(TAG_HP_INIT, true);
            zombie.setHealth(zombie.getMaxHealth());
        }

        // Strict line-of-sight player targeting + no telepathic wall aggro
        ZombieSensoryHandler.configureZombieTargeting(zombie);
        addAnimalTargetGoal(zombie);
        addLadderClimbGoal(zombie);
        addBlockBreakGoal(zombie, isJuggernaut);
        if (isLeaper) {
            addLeaperGoal(zombie);
        }
    }

    public static void stripVisibleArmor(Zombie zombie) {
        for (EquipmentSlot slot : new EquipmentSlot[]{
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
        }) {
            zombie.setItemSlot(slot, ItemStack.EMPTY);
            zombie.setDropChance(slot, 0.0F);
        }
        zombie.setCanPickUpLoot(false);
    }

    @SubscribeEvent
    public void onLivingFall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie)) {
            return;
        }
        String role = zombie.getPersistentData().getString(TAG_ROLE);
        if (ROLE_LEAPER.equals(role)) {
            // Adjusted safe fall height for the boosted high leap
            if (event.getDistance() <= 14.0F) {
                event.setCanceled(true);
            } else {
                event.setDamageMultiplier(0.20F);
            }
        }
    }

    private void applySpeedTarget(Zombie zombie, double targetSpeed, String modifierName) {
        AttributeInstance speedAttr = zombie.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speedAttr != null && speedAttr.getModifier(ZOMBIE_SPEED_UUID) == null) {
            double delta = targetSpeed - speedAttr.getValue();
            if (Math.abs(delta) > 0.001D) {
                speedAttr.addPermanentModifier(new AttributeModifier(
                        ZOMBIE_SPEED_UUID,
                        modifierName,
                        delta,
                        AttributeModifier.Operation.ADDITION
                ));
            }
        }
    }

    private void addAnimalFleeGoal(Animal animal) {
        for (WrappedGoal wrapped : animal.goalSelector.getAvailableGoals()) {
            if (wrapped.getGoal() instanceof AnimalFleeZombieGoal) {
                return;
            }
        }
        animal.goalSelector.addGoal(1, new AnimalFleeZombieGoal(animal));
    }

    private void addAnimalTargetGoal(Zombie zombie) {
        for (WrappedGoal wrapped : zombie.targetSelector.getAvailableGoals()) {
            if (wrapped.getGoal() instanceof ZombieAttackAnimalGoal) {
                return;
            }
        }
        zombie.targetSelector.addGoal(4, new ZombieAttackAnimalGoal(zombie));
    }

    private void addLadderClimbGoal(Zombie zombie) {
        for (WrappedGoal wrapped : zombie.goalSelector.getAvailableGoals()) {
            if (wrapped.getGoal() instanceof ZombieClimbLadderGoal) {
                return;
            }
        }
        zombie.goalSelector.addGoal(2, new ZombieClimbLadderGoal(zombie));
    }

    private void addBlockBreakGoal(Zombie zombie, boolean isJuggernaut) {
        for (WrappedGoal wrapped : zombie.goalSelector.getAvailableGoals()) {
            if (wrapped.getGoal() instanceof ZombieBreakBlockGoal) {
                return;
            }
        }
        zombie.goalSelector.addGoal(3, new ZombieBreakBlockGoal(zombie, isJuggernaut));
    }

    private void addLeaperGoal(Zombie zombie) {
        for (WrappedGoal wrapped : zombie.goalSelector.getAvailableGoals()) {
            if (wrapped.getGoal() instanceof ZombieLeapAtTargetGoal) {
                return;
            }
        }
        zombie.goalSelector.addGoal(1, new ZombieLeapAtTargetGoal(zombie));
    }

    @SubscribeEvent
    public void onZombieDrops(LivingDropsEvent event) {
        if (!(event.getEntity() instanceof Zombie zombie)) {
            return;
        }
        if (zombie.getType() == EntityType.ZOMBIFIED_PIGLIN) {
            return;
        }

        RandomSource random = zombie.getRandom();
        double x = zombie.getX();
        double y = zombie.getY();
        double z = zombie.getZ();

        // Compensate drops from replaced mobs (Skeleton -> Bone, Spider -> String, Creeper -> Gunpowder)
        if (random.nextFloat() < 0.20F) {
            int count = 1 + random.nextInt(3);
            event.getDrops().add(new ItemEntity(zombie.level(), x, y, z, new ItemStack(Items.BONE, count)));
        }
        if (random.nextFloat() < 0.17F) {
            int count = 1 + random.nextInt(3);
            event.getDrops().add(new ItemEntity(zombie.level(), x, y, z, new ItemStack(Items.STRING, count)));
        }
        if (random.nextFloat() < 0.10F) {
            int count = 1 + random.nextInt(2);
            event.getDrops().add(new ItemEntity(zombie.level(), x, y, z, new ItemStack(Items.GUNPOWDER, count)));
        }
    }

    @SubscribeEvent
    public void onLevelTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (!(event.level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!serverLevel.dimension().equals(Level.OVERWORLD)) {
            return;
        }
        if (serverLevel.getDifficulty() == Difficulty.PEACEFUL) {
            return;
        }
        if (!serverLevel.isDay()) {
            return;
        }
        if (serverLevel.getGameTime() % 200L != 0L) {
            return;
        }

        List<ServerPlayer> players = serverLevel.players();
        if (players.isEmpty()) {
            return;
        }

        RandomSource random = serverLevel.getRandom();
        ServerPlayer player = players.get(random.nextInt(players.size()));

        int nearbyZombies = serverLevel.getEntitiesOfClass(
                Zombie.class,
                player.getBoundingBox().inflate(64.0D)
        ).size();
        if (nearbyZombies >= 24) {
            return;
        }

        double angle = random.nextDouble() * Math.PI * 2.0D;
        double dist = 24.0D + random.nextDouble() * 32.0D;
        int baseX = (int) Math.floor(player.getX() + Math.cos(angle) * dist);
        int baseZ = (int) Math.floor(player.getZ() + Math.sin(angle) * dist);

        BlockPos checkPos = new BlockPos(baseX, 0, baseZ);
        if (!serverLevel.isLoaded(checkPos)) {
            return;
        }

        BlockPos surfacePos = serverLevel.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, checkPos);
        BlockState groundState = serverLevel.getBlockState(surfacePos.below());
        if (!groundState.blocksMotion()
                || !groundState.getFluidState().isEmpty()
                || !serverLevel.getFluidState(surfacePos).isEmpty()) {
            return;
        }

        int groupSize = random.nextFloat() < 0.40F ? 3 + random.nextInt(5) : 1;
        for (int i = 0; i < groupSize; i++) {
            int ox = (i == 0) ? 0 : (random.nextInt(7) - 3);
            int oz = (i == 0) ? 0 : (random.nextInt(7) - 3);
            BlockPos candidate = new BlockPos(baseX + ox, 0, baseZ + oz);
            if (!serverLevel.isLoaded(candidate)) {
                continue;
            }
            BlockPos spawnPos = serverLevel.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, candidate);
            BlockState below = serverLevel.getBlockState(spawnPos.below());
            if (!below.blocksMotion()
                    || !below.getFluidState().isEmpty()
                    || !serverLevel.getFluidState(spawnPos).isEmpty()) {
                continue;
            }
            spawnZombieAt(
                    serverLevel,
                    spawnPos.getX() + 0.5D,
                    spawnPos.getY(),
                    spawnPos.getZ() + 0.5D,
                    random.nextFloat() * 360.0F,
                    0.0F
            );
        }
    }

    private void spawnZombieAt(ServerLevel level, double x, double y, double z, float yaw, float pitch) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            return;
        }
        zombie.moveTo(x, y, z, yaw, pitch);
        zombie.finalizeSpawn(
                level,
                level.getCurrentDifficultyAt(zombie.blockPosition()),
                MobSpawnType.NATURAL,
                null,
                null
        );
        stripVisibleArmor(zombie);
        level.addFreshEntity(zombie);
    }

    public static class ZombieAttackAnimalGoal extends NearestAttackableTargetGoal<Animal> {
        public ZombieAttackAnimalGoal(Zombie zombie) {
            super(zombie, Animal.class, true);
        }
    }

    public static class AnimalFleeZombieGoal extends AvoidEntityGoal<Zombie> {
        public AnimalFleeZombieGoal(Animal animal) {
            super(animal, Zombie.class, 16.0F, 1.30D, 1.65D);
        }

        @Override
        public boolean canUse() {
            if (this.mob instanceof TamableAnimal tamable && tamable.isTame()) {
                return false;
            }
            return super.canUse();
        }
    }
}
