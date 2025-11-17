package io.github.glxyarcane.signshopfabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.*;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.entity.SignText;
import net.minecraft.command.argument.IdentifierArgumentType;
import net.minecraft.inventory.Inventory;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public class SignshopfabricMain implements ModInitializer {
    public static final String MOD_ID = "signshop";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final Map<BlockPos, ShopData> SHOP_REGISTRY = new HashMap<>();
    private static final Map<UUID, BlockPos> LINKING_MODE = new HashMap<>();
    private static final Map<UUID, ShopConfig> PENDING_SHOPS = new HashMap<>();

    @Override
    public void onInitialize() {
        LOGGER.info("SignShop initializing...");

        UseBlockCallback.EVENT.register(this::onUseBlock);
        PlayerBlockBreakEvents.AFTER.register(this::onBlockBreak);

        // Register commands
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(
                    literal("signshop")
                            .then(literal("sell")
                                    .then(argument("amount", IntegerArgumentType.integer(1))
                                            .then(argument("item", IdentifierArgumentType.identifier())
                                                    .suggests((context, builder) -> {
                                                        // Auto-complete with all registered items
                                                        Registries.ITEM.getIds().forEach(id -> builder.suggest(id.toString()));
                                                        return builder.buildFuture();
                                                    })
                                                    .executes(context -> {
                                                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                                                        int amount = IntegerArgumentType.getInteger(context, "amount");
                                                        Identifier itemId = IdentifierArgumentType.getIdentifier(context, "item");

                                                        if (!Registries.ITEM.containsId(itemId)) {
                                                            player.sendMessage(Text.literal("§cInvalid item: " + itemId), false);
                                                            return 0;
                                                        }

                                                        ShopConfig config = PENDING_SHOPS.computeIfAbsent(player.getUuid(), k -> new ShopConfig());
                                                        config.sellAmount = amount;
                                                        config.sellItem = itemId.toString();

                                                        player.sendMessage(Text.literal("§aSet shop to sell: §f" + amount + "x " + itemId), false);

                                                        if (config.isComplete()) {
                                                            player.sendMessage(Text.literal("§eShop configured! Now link a chest and sign with the Shop Linker."), false);
                                                        } else {
                                                            player.sendMessage(Text.literal("§eNow set the price with: §f/signshop price <amount> <item>"), false);
                                                        }

                                                        return 1;
                                                    })
                                            )
                                    )
                            )
                            .then(literal("price")
                                    .then(argument("amount", IntegerArgumentType.integer(1))
                                            .then(argument("item", IdentifierArgumentType.identifier())
                                                    .suggests((context, builder) -> {
                                                        Registries.ITEM.getIds().forEach(id -> builder.suggest(id.toString()));
                                                        return builder.buildFuture();
                                                    })
                                                    .executes(context -> {
                                                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                                                        int amount = IntegerArgumentType.getInteger(context, "amount");
                                                        Identifier itemId = IdentifierArgumentType.getIdentifier(context, "item");

                                                        if (!Registries.ITEM.containsId(itemId)) {
                                                            player.sendMessage(Text.literal("§cInvalid item: " + itemId), false);
                                                            return 0;
                                                        }

                                                        ShopConfig config = PENDING_SHOPS.computeIfAbsent(player.getUuid(), k -> new ShopConfig());
                                                        config.priceAmount = amount;
                                                        config.priceItem = itemId.toString();

                                                        player.sendMessage(Text.literal("§aSet shop price: §f" + amount + "x " + itemId), false);

                                                        if (config.isComplete()) {
                                                            player.sendMessage(Text.literal("§eShop configured! Now link a chest and sign with the Shop Linker (Wooden Hoe)."), false);
                                                        } else {
                                                            player.sendMessage(Text.literal("§eNow set what to sell with: §f/signshop sell <amount> <item>"), false);
                                                        }

                                                        return 1;
                                                    })
                                            )
                                    )
                            )
                            .then(literal("clear")
                                    .executes(context -> {
                                        ServerPlayerEntity player = context.getSource().getPlayerOrThrow();
                                        PENDING_SHOPS.remove(player.getUuid());
                                        player.sendMessage(Text.literal("§aCleared your shop configuration."), false);
                                        return 1;
                                    })
                            )
            );
        });
    }

    private ActionResult onUseBlock(PlayerEntity player, World world, Hand hand, BlockHitResult hitResult) {
        if (world.isClient()) return ActionResult.PASS;

        BlockPos pos = hitResult.getBlockPos();
        BlockState state = world.getBlockState(pos);
        ItemStack heldItem = player.getStackInHand(hand);

        // Check if player is holding the linking tool (stick)
        if (heldItem.isOf(Items.WOODEN_HOE)) {

            // Check if clicking a container
            if (state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock) {
                LINKING_MODE.put(player.getUuid(), pos);
                player.sendMessage(Text.literal("§aContainer selected! Now right-click the shop sign to link."), false);
                return ActionResult.SUCCESS;
            }

            // Check if clicking a sign
            if (state.getBlock() instanceof SignBlock || state.getBlock() instanceof WallSignBlock) {
                BlockEntity be = world.getBlockEntity(pos);
                if (be instanceof SignBlockEntity sign) {
                    String firstLine = getSignLine(sign);

                    if (firstLine.equals("[Shop]")) {
                        BlockPos containerPos = LINKING_MODE.get(player.getUuid());
                        ShopConfig config = PENDING_SHOPS.get(player.getUuid());

                        if (containerPos == null) {
                            player.sendMessage(Text.literal("§cPlease select a container first!"), false);
                            return ActionResult.FAIL;
                        }

                        if (config == null || !config.isComplete()) {
                            player.sendMessage(Text.literal("§cPlease configure your shop first with /signshop commands!"), false);
                            return ActionResult.FAIL;
                        }

                        // Create the shop
                        ShopData shopData = new ShopData(
                                config.sellAmount, config.sellItem,
                                config.priceAmount, config.priceItem,
                                containerPos, player.getUuid()
                        );

                        SHOP_REGISTRY.put(pos, shopData);
                        LINKING_MODE.remove(player.getUuid());
                        PENDING_SHOPS.remove(player.getUuid());

                        // Update sign text to display shop info
                        updateSignDisplay(sign, shopData, world, pos);

                        player.sendMessage(Text.literal(String.format(
                                "§aYour shop is finished! You are selling %d %s for %d %s",
                                shopData.sellAmount, getItemName(shopData.sellItem),
                                shopData.priceAmount, getItemName(shopData.priceItem)
                        )), false);

                        return ActionResult.SUCCESS;
                    }
                }
            }
            return ActionResult.SUCCESS;
        }

        // Handle shop purchases
        if (state.getBlock() instanceof SignBlock || state.getBlock() instanceof WallSignBlock) {
            BlockEntity be = world.getBlockEntity(pos);
            if (be instanceof SignBlockEntity sign) {
                String firstLine = getSignLine(sign);

                if (firstLine.equals("[Shop]") && SHOP_REGISTRY.containsKey(pos)) {
                    ShopData shop = SHOP_REGISTRY.get(pos);
                    return processPurchase(player, world, shop, pos, sign);
                }
            }
        }

        return ActionResult.PASS;
    }

    private String getSignLine(SignBlockEntity sign) {
        return sign.getFrontText().getMessage(0, false).getString();
    }

    private String getItemName(String itemId) {
        Identifier id = Identifier.tryParse(itemId);
        if (id != null && Registries.ITEM.containsId(id)) {
            return Registries.ITEM.get(id).getName().getString();
        }
        return itemId;
    }

    private void updateSignDisplay(SignBlockEntity sign, ShopData shop, World world, BlockPos pos) {
        try {
            // Create display text (will be truncated by sign but that's OK)
            String sellName = getShortItemName(shop.sellItem);
            String priceName = getShortItemName(shop.priceItem);

            SignText frontText = sign.getFrontText()
                    .withMessage(1, Text.literal(shop.sellAmount + " " + sellName))
                    .withMessage(3, Text.literal(shop.priceAmount + " " + priceName));

            sign.setText(frontText, true);

            // Check stock and apply effects
            updateSignEffects(sign, shop, world, pos);

            sign.markDirty();
            world.updateListeners(pos, sign.getCachedState(), sign.getCachedState(), Block.NOTIFY_ALL);
        } catch (Exception e) {
            LOGGER.error("Failed to update sign display", e);
        }
    }

    private void updateSignEffects(SignBlockEntity sign, ShopData shop, World world, BlockPos pos) {
        BlockEntity containerBE = world.getBlockEntity(shop.containerPos);
        if (!(containerBE instanceof Inventory container)) return;

        Identifier sellItemId = Identifier.tryParse(shop.sellItem);
        if (sellItemId == null || !Registries.ITEM.containsId(sellItemId)) return;

        ItemStack required = new ItemStack(Registries.ITEM.get(sellItemId), shop.sellAmount);
        boolean hasStock = containerHasItems(container, required);

        SignText frontText = sign.getFrontText();

        if (hasStock) {
            // In stock: Apply glowing effect
            frontText = frontText.withGlowing(true);
            frontText = frontText.withColor(DyeColor.BLACK);
        } else {
            // Out of stock: Make text red and remove glow
            frontText = frontText.withGlowing(false);
            frontText = frontText.withColor(DyeColor.RED);
        }

        sign.setText(frontText, true);
        sign.markDirty();
        world.updateListeners(pos, sign.getCachedState(), sign.getCachedState(), Block.NOTIFY_ALL);
    }

    private String getShortItemName(String itemId) {
        Identifier id = Identifier.tryParse(itemId);
        if (id != null) {
            String path = id.getPath();
            return path.replace("_", " ");
        }
        return itemId;
    }

    private ActionResult processPurchase(PlayerEntity player, World world, ShopData shop, BlockPos signPos, SignBlockEntity sign) {
        BlockEntity containerBE = world.getBlockEntity(shop.containerPos);
        if (!(containerBE instanceof Inventory container)) {
            player.sendMessage(Text.literal("§cShop container not found!"), false);
            return ActionResult.FAIL;
        }

        // Get item types
        Identifier sellItemId = Identifier.tryParse(shop.sellItem);
        Identifier priceItemId = Identifier.tryParse(shop.priceItem);

        if (sellItemId == null || priceItemId == null ||
                !Registries.ITEM.containsId(sellItemId) || !Registries.ITEM.containsId(priceItemId)) {

            player.playSound(SoundEvents.ENTITY_VILLAGER_NO, 0.7F, 1.0F);
            player.sendMessage(Text.literal("§cInvalid item in shop!"), false);
            return ActionResult.FAIL;
        }

        ItemStack sellItemStack = new ItemStack(Registries.ITEM.get(sellItemId), shop.sellAmount);
        ItemStack priceItemStack = new ItemStack(Registries.ITEM.get(priceItemId), shop.priceAmount);

        // Check if player has enough currency
        if (!hasEnoughItems(player, priceItemStack)) {

            player.playSound(SoundEvents.ENTITY_VILLAGER_NO, 0.7F, 1.0F);
            player.sendMessage(Text.literal("§cYou can't afford this!"), false);
            return ActionResult.FAIL;
        }

        // Check if shop has enough stock
        if (!containerHasItems(container, sellItemStack)) {
            player.sendMessage(Text.literal("§cThis shop is out of stock!"), false);
            notifyShopOwner(world, shop);

            player.playSound(SoundEvents.ENTITY_VILLAGER_NO, 0.7F, 1.0F);
            // Update sign to show out of stock
            updateSignEffects(sign, shop, world, signPos);
            return ActionResult.FAIL;
        }

        // Process transaction
        removeItemsFromPlayer(player, priceItemStack);
        addItemsToInventory(container, priceItemStack);
        removeItemsFromInventory(container, sellItemStack);
        giveItemsToPlayer(player, sellItemStack);

        player.sendMessage(Text.literal(String.format(
                "§aPurchased %d %s for %d %s",
                shop.sellAmount, getItemName(shop.sellItem),
                shop.priceAmount, getItemName(shop.priceItem)
        )), false);

        player.playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, 0.7F, 1.0F);

        // Update sign effects after purchase
        updateSignEffects(sign, shop, world, signPos);

        return ActionResult.SUCCESS;
    }

    private boolean hasEnoughItems(PlayerEntity player, ItemStack required) {
        int count = 0;
        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (ItemStack.areItemsEqual(stack, required)) {
                count += stack.getCount();
            }
        }
        return count >= required.getCount();
    }

    private boolean containerHasItems(Inventory container, ItemStack required) {
        int count = 0;
        for (int i = 0; i < container.size(); i++) {
            ItemStack stack = container.getStack(i);
            if (ItemStack.areItemsEqual(stack, required)) {
                count += stack.getCount();
            }
        }
        return count >= required.getCount();
    }

    private void removeItemsFromPlayer(PlayerEntity player, ItemStack toRemove) {
        int remaining = toRemove.getCount();
        for (int i = 0; i < player.getInventory().size() && remaining > 0; i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (ItemStack.areItemsEqual(stack, toRemove)) {
                int toTake = Math.min(remaining, stack.getCount());
                stack.decrement(toTake);
                remaining -= toTake;
            }
        }
    }

    private void removeItemsFromInventory(Inventory inv, ItemStack toRemove) {
        int remaining = toRemove.getCount();
        for (int i = 0; i < inv.size() && remaining > 0; i++) {
            ItemStack stack = inv.getStack(i);
            if (ItemStack.areItemsEqual(stack, toRemove)) {
                int toTake = Math.min(remaining, stack.getCount());
                stack.decrement(toTake);
                remaining -= toTake;
            }
        }
        inv.markDirty();
    }

    private void addItemsToInventory(Inventory inv, ItemStack toAdd) {
        int remaining = toAdd.getCount();

        // First, try to stack with existing items
        for (int i = 0; i < inv.size() && remaining > 0; i++) {
            ItemStack stack = inv.getStack(i);
            if (ItemStack.areItemsEqual(stack, toAdd) && stack.getCount() < stack.getMaxCount()) {
                int canAdd = Math.min(remaining, stack.getMaxCount() - stack.getCount());
                stack.increment(canAdd);
                remaining -= canAdd;
            }
        }

        // Then, fill empty slots
        for (int i = 0; i < inv.size() && remaining > 0; i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) {
                ItemStack newStack = toAdd.copy();
                newStack.setCount(Math.min(remaining, toAdd.getMaxCount()));
                inv.setStack(i, newStack);
                remaining -= newStack.getCount();
            }
        }
        inv.markDirty();
    }

    private void giveItemsToPlayer(PlayerEntity player, ItemStack toGive) {
        player.getInventory().insertStack(toGive.copy());
    }

    private void notifyShopOwner(World world, ShopData shop) {
        PlayerEntity owner = world.getPlayerByUuid(shop.ownerUuid);
        if (owner != null) {
            owner.sendMessage(Text.literal("§e[Shop Alert] One of your shops is out of stock!"), false);
            owner.playSound(SoundEvents.UI_STONECUTTER_SELECT_RECIPE, 0.7F, 1.0F);
        }
    }

    private void onBlockBreak(World world, PlayerEntity player, BlockPos pos, BlockState state, BlockEntity blockEntity) {
        if (world.isClient()) return;

        // Remove shop if sign is broken
        SHOP_REGISTRY.remove(pos);

        // Remove shops if their container is broken
        SHOP_REGISTRY.entrySet().removeIf(entry -> entry.getValue().containerPos.equals(pos));
    }

    // Shop configuration class (temporary storage)
    private static class ShopConfig {
        int sellAmount = 0;
        String sellItem = null;
        int priceAmount = 0;
        String priceItem = null;

        boolean isComplete() {
            return sellItem != null && priceItem != null && sellAmount > 0 && priceAmount > 0;
        }
    }

    // Shop data class (active shops)
    private static class ShopData {
        int sellAmount;
        String sellItem;
        int priceAmount;
        String priceItem;
        BlockPos containerPos;
        UUID ownerUuid;

        ShopData(int sellAmount, String sellItem, int priceAmount, String priceItem, BlockPos containerPos, UUID ownerUuid) {
            this.sellAmount = sellAmount;
            this.sellItem = sellItem;
            this.priceAmount = priceAmount;
            this.priceItem = priceItem;
            this.containerPos = containerPos;
            this.ownerUuid = ownerUuid;
        }
    }
}