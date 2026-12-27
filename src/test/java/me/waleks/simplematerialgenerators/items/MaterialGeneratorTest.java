package me.waleks.simplematerialgenerators.items;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import io.github.thebusybiscuit.slimefun4.api.MinecraftVersion;
import io.github.thebusybiscuit.slimefun4.api.events.PlayerRightClickEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import java.util.Optional;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import me.waleks.simplematerialgenerators.SimpleMaterialGenerators;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Real generator tick/cleanup methods with mocked core/plugin services and a Bukkit test world. */
class MaterialGeneratorTest {
    private ServerMock server;
    private YamlConfiguration config;
    private MaterialGenerator generator;
    private Block block;
    private MockedStatic<Slimefun> core;

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        // RecipeType's static vanilla/Slimefun display items require core identity services.
        // These services are not the generator, inventory, progress map or tick implementation.
        core = mockStatic(Slimefun.class, RETURNS_DEEP_STUBS);
        Slimefun corePlugin = mock(Slimefun.class);
        when(corePlugin.namespace()).thenReturn("slimefun");
        core.when(Slimefun::instance).thenReturn(corePlugin);
        core.when(Slimefun::getMinecraftVersion).thenReturn(MinecraftVersion.UNIT_TEST);
        var plugin = mock(SimpleMaterialGenerators.class);
        config = new YamlConfiguration();
        when(plugin.getConfig()).thenReturn(config);
        var stack = mock(SlimefunItemStack.class);
        when(stack.getItemId()).thenReturn("SMG_GENERATOR_COBBLESTONE");
        generator = new MaterialGenerator(plugin, mock(ItemGroup.class), stack, mock(RecipeType.class), new ItemStack[9], 4, "cobblestone");
        generator.setItem(new ItemStack(Material.COBBLESTONE));
        block = server.addSimpleWorld("generator-world").getBlockAt(-17, 70, -17);
        block.setType(Material.STONE);
        block.getRelative(BlockFace.UP).setType(Material.CHEST);
        MaterialGenerator.clearAllProgress();
    }

    @AfterEach void tearDown() {
        MaterialGenerator.clearAllProgress();
        if (core != null) core.close();
        MockBukkit.unmock();
    }

    private Inventory target(Block source) {
        return ((InventoryHolder) source.getRelative(BlockFace.UP).getState()).getInventory();
    }
    private void tick(Block source, int count) { for (int i = 0; i < count; i++) generator.tick(source); }
    private int count(Inventory inventory) {
        int result = 0;
        for (ItemStack item : inventory.getStorageContents()) if (item != null && !item.getType().isAir()) result += item.getAmount();
        return result;
    }

    @Test void statusClickRespectsPlacementAndOffhand() {
        var event = mock(PlayerRightClickEvent.class);
        var player = mock(Player.class);
        when(event.getPlayer()).thenReturn(player);
        when(event.getClickedBlock()).thenReturn(Optional.of(block));
        when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND, EquipmentSlot.HAND);
        when(player.isSneaking()).thenReturn(true, false);
        generator.showStatus(event);
        generator.showStatus(event);
        verify(event, never()).cancel();
        verify(player, never()).sendMessage(any(Component.class));
        generator.showStatus(event);
        verify(event).cancel();
        verify(player, never()).sendActionBar(any(Component.class));
        verify(player).sendMessage(Component.text("[SMG] This machine is active. Check the chest above for items.", NamedTextColor.GREEN));
    }

    @Test void statusTracksStorageAndSettingsWithoutChangingProduction() {
        block.getRelative(BlockFace.UP).setType(Material.AIR);
        assertEquals(Component.text("[SMG] This machine needs a chest above it to collect items. Sneak and right-click the top with a chest.", NamedTextColor.RED), generator.status(block));
        block.getRelative(BlockFace.UP).setType(Material.CHEST);
        var inv = target(block);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, new ItemStack(Material.DIRT, 63));
        tick(block, 3);
        assertEquals(Component.text("[SMG] Output paused. Make room in the container above to resume.", NamedTextColor.YELLOW), generator.status(block));
        inv.setItem(0, new ItemStack(Material.COBBLESTONE, 63));
        assertEquals(Component.text("[SMG] This machine is active. Check the chest above for items.", NamedTextColor.GREEN), generator.status(block));
        assertEquals(63, inv.getItem(0).getAmount());
        tick(block, 1);
        assertEquals(64, inv.getItem(0).getAmount());
        config.set("generators.cobblestone.enabled", false);
        generator.refreshSettings();
        assertEquals(Component.text("[SMG] This generator is disabled. Ask a server admin for help.", NamedTextColor.RED), generator.status(block));
    }

    @Test void configuredCadenceAndOutputRemainExact() {
        tick(block, 3); assertEquals(0, count(target(block)));
        tick(block, 1); assertEquals(1, count(target(block)));
        tick(block, 36); assertEquals(10, count(target(block)));
        assertEquals("SMG_GENERATOR_COBBLESTONE", generator.getId());
    }

    @Test void oneThousandTicksDoNotChangeProductionRate() {
        tick(block, 1000); assertEquals(250, count(target(block)));
    }

    @Test void fullTargetRetainsReadyProgressUntilSpaceExists() {
        var inv = target(block);
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, new ItemStack(Material.DIRT, 64));
        tick(block, 12); assertEquals(inv.getSize() * 64, count(inv));
        inv.setItem(0, null); tick(block, 1);
        assertEquals(Material.COBBLESTONE, inv.getItem(0).getType());
        assertEquals(1, inv.getItem(0).getAmount());
    }

    @Test void absentTargetClearsProgressWithoutCreatingItems() {
        tick(block, 3); block.getRelative(BlockFace.UP).setType(Material.AIR); tick(block, 1);
        block.getRelative(BlockFace.UP).setType(Material.CHEST); tick(block, 3);
        assertEquals(0, count(target(block))); tick(block, 1); assertEquals(1, count(target(block)));
    }

    @Test void disabledGeneratorClearsProgress() {
        tick(block, 3); config.set("generators.cobblestone.enabled", false); generator.refreshSettings(); tick(block, 1);
        config.set("generators.cobblestone.enabled", true); generator.refreshSettings(); tick(block, 3);
        assertEquals(0, count(target(block))); tick(block, 1); assertEquals(1, count(target(block)));
    }

    @Test void minimumRateRemainsTwoTicks() {
        config.set("generators.cobblestone.rate", -100); generator.refreshSettings();
        tick(block, 1); assertEquals(0, count(target(block)));
        tick(block, 1); assertEquals(1, count(target(block)));
    }

    @Test void outputTemplateIsDetachedAndMetadataSurvives() {
        var output = new ItemStack(Material.DIAMOND);
        var meta = output.getItemMeta();
        var key = NamespacedKey.fromString("old:opaque_count");
        meta.getPersistentDataContainer().set(key, PersistentDataType.LONG, 9007199254740993L);
        output.setItemMeta(meta); var expected = output.clone();
        generator.setItem(output); output.setAmount(7); tick(block, 4);
        assertEquals(expected, target(block).getItem(0));
    }

    @Test void blockCleanupDoesNotResetNeighbors() {
        Block other = block.getRelative(BlockFace.EAST); other.getRelative(BlockFace.UP).setType(Material.CHEST);
        tick(block, 3); tick(other, 3); MaterialGenerator.clearProgress(block);
        tick(block, 1); tick(other, 1);
        assertEquals(0, count(target(block))); assertEquals(1, count(target(other)));
    }

    @Test void chunkCleanupHandlesNegativeCoordinatesAndPreservesOtherChunks() {
        Block other = block.getWorld().getBlockAt(32, 70, 32); other.getRelative(BlockFace.UP).setType(Material.CHEST);
        tick(block, 3); tick(other, 3); MaterialGenerator.clearProgress(block.getChunk());
        tick(block, 1); tick(other, 1);
        assertEquals(0, count(target(block))); assertEquals(1, count(target(other)));
    }

    @Test void worldCleanupPreservesOtherWorldsAtSameCoordinates() {
        Block other = server.addSimpleWorld("other-world").getBlockAt(-17, 70, -17); other.getRelative(BlockFace.UP).setType(Material.CHEST);
        tick(block, 3); tick(other, 3); MaterialGenerator.clearProgress(block.getWorld());
        tick(block, 1); tick(other, 1);
        assertEquals(0, count(target(block))); assertEquals(1, count(target(other)));
    }

    @Test void globalCleanupResetsTransientProgress() {
        tick(block, 3); MaterialGenerator.clearAllProgress(); tick(block, 1);
        assertEquals(0, count(target(block)));
    }
}
