package com.bluescythexx;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Predicate;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryUtil;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.phys.Vec3;

import com.mojang.brigadier.Command;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientBlockEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;

public class BlueScytheXX implements ClientModInitializer {
	public static final String MOD_ID = "bluescythexx";

	/** Master switch for the whole ESP. */
	public static boolean enabled = true;

	// Combat helper modules (only work where combatAllowed() is true).
	public static boolean maceSwap = false;
	public static boolean stunSlam = false;
	public static boolean crystalSwap = false;
	public static boolean cartSwap = false;

	// Servers the player has explicitly allowed with /bluescythexx allow.
	private static final Set<String> allowedServers = new HashSet<>();

	private static final RenderPipeline FILLED_THROUGH_WALLS = RenderPipelines.register(
			RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
					.withLocation(Identifier.fromNamespaceAndPath(MOD_ID, "pipeline/spawner_esp_through_walls"))
					.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
					.build()
	);

	private static final ByteBufferBuilder allocator = new ByteBufferBuilder(RenderType.SMALL_BUFFER_SIZE);
	private static final Vector4f COLOR_MODULATOR = new Vector4f(1f, 1f, 1f, 1f);
	private static final Vector3f MODEL_OFFSET = new Vector3f();
	private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();

	private record Detected(BlockPos pos, SpawnerType type) {
	}

	private BufferBuilder buffer;
	private MappableRingBuffer vertexBuffer;

	private KeyMapping openGuiKey;
	private KeyMapping crystalKey;
	private KeyMapping cartKey;
	private int previousSlot = -1;
	private int restoreTicks = 0;
	private int tickCounter = 0;

	// All spawner block entities currently loaded on the client.
	private final Map<BlockPos, SpawnerBlockEntity> spawners = new HashMap<>();
	// Spawners whose mob type is one we know about.
	private List<Detected> detected = new ArrayList<>();

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		openGuiKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.bluescythexx.open_gui",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_BACKSPACE,
				category
		));
		crystalKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.bluescythexx.crystal_swap",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_UNKNOWN,
				category
		));
		cartKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.bluescythexx.cart_swap",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_UNKNOWN,
				category
		));

		loadAllowedServers();

		// Mace Swap / Stun Slam: choose the right weapon at the moment of the hit.
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
			Minecraft mc = Minecraft.getInstance();
			if (!mc.isSameThread() || player != mc.player || !combatAllowed()) {
				return InteractionResult.PASS;
			}
			if (!(entity instanceof LivingEntity target)) {
				return InteractionResult.PASS;
			}
			Inventory inv = player.getInventory();
			int wanted = -1;
			if (stunSlam && target.isBlocking()) {
				wanted = findHotbarSlot(inv, stack -> stack.is(ItemTags.AXES));
			}
			if (wanted < 0 && maceSwap && player.fallDistance > 1.5) {
				wanted = findHotbarSlot(inv, stack -> stack.is(Items.MACE));
			}
			if (wanted >= 0 && wanted != inv.getSelectedSlot()) {
				if (previousSlot < 0) {
					previousSlot = inv.getSelectedSlot();
				}
				inv.setSelectedSlot(wanted);
				restoreTicks = 3;
			}
			return InteractionResult.PASS;
		});

		ClientBlockEntityEvents.BLOCK_ENTITY_LOAD.register((blockEntity, world) -> {
			if (blockEntity instanceof SpawnerBlockEntity spawner) {
				spawners.put(blockEntity.getBlockPos().immutable(), spawner);
			}
		});

		ClientBlockEntityEvents.BLOCK_ENTITY_UNLOAD.register((blockEntity, world) -> {
			if (blockEntity instanceof SpawnerBlockEntity) {
				spawners.remove(blockEntity.getBlockPos());
			}
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openGuiKey.consumeClick()) {
				if (client.screen == null && client.level != null) {
					client.setScreen(new BlueScytheScreen());
				}
			}

			if (client.player != null) {
				while (crystalKey.consumeClick()) {
					if (crystalSwap && combatAllowed()) {
						selectItem(client.player.getInventory(), Items.END_CRYSTAL);
					}
				}
				while (cartKey.consumeClick()) {
					if (cartSwap && combatAllowed()) {
						selectItem(client.player.getInventory(), Items.TNT_MINECART);
					}
				}
				if (previousSlot >= 0 && --restoreTicks <= 0) {
					client.player.getInventory().setSelectedSlot(previousSlot);
					previousSlot = -1;
				}
			}

			if (client.level == null) {
				spawners.clear();
				detected = new ArrayList<>();
				return;
			}
			if (++tickCounter < 20) {
				return;
			}
			tickCounter = 0;
			refreshDetected(client);
		});

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommandManager.literal(MOD_ID)
						.executes(context -> {
							enabled = !enabled;
							context.getSource().sendFeedback(Component.literal("B L U E S C Y T H E X ESP " + (enabled ? "enabled" : "disabled")));
							return Command.SINGLE_SUCCESS;
						})
						.then(ClientCommandManager.literal("allow").executes(context -> {
							ServerData server = Minecraft.getInstance().getCurrentServer();
							if (server == null) {
								context.getSource().sendFeedback(Component.literal("Join your server first, then run this. Singleplayer is always allowed."));
							} else {
								allowedServers.add(server.ip.toLowerCase(Locale.ROOT));
								saveAllowedServers();
								context.getSource().sendFeedback(Component.literal("Combat modules allowed on " + server.ip));
							}
							return Command.SINGLE_SUCCESS;
						}))
						.then(ClientCommandManager.literal("disallow").executes(context -> {
							ServerData server = Minecraft.getInstance().getCurrentServer();
							if (server != null) {
								allowedServers.remove(server.ip.toLowerCase(Locale.ROOT));
								saveAllowedServers();
								context.getSource().sendFeedback(Component.literal("Combat modules locked on " + server.ip));
							}
							return Command.SINGLE_SUCCESS;
						}))));

		WorldRenderEvents.BEFORE_TRANSLUCENT.register(this::renderSpawners);

		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> close());
	}

	private void refreshDetected(Minecraft client) {
		HolderLookup.Provider registries = client.level.registryAccess();
		List<Detected> found = new ArrayList<>();
		for (Map.Entry<BlockPos, SpawnerBlockEntity> entry : spawners.entrySet()) {
			SpawnerType type = spawnerType(entry.getValue(), registries);
			if (type != null) {
				found.add(new Detected(entry.getKey(), type));
			}
		}
		detected = found;
	}

	private static SpawnerType spawnerType(BlockEntity blockEntity, HolderLookup.Provider registries) {
		CompoundTag tag = blockEntity.saveWithoutMetadata(registries);
		return tag.getCompound("SpawnData")
				.flatMap(data -> data.getCompound("entity"))
				.flatMap(entity -> entity.getString("id"))
				.map(SpawnerType::fromEntityId)
				.orElse(null);
	}

	// ---- Combat module helpers ----

	/** Combat modules run in singleplayer, or on servers the player added with /bluescythexx allow. */
	public static boolean combatAllowed() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return false;
		}
		if (mc.getSingleplayerServer() != null) {
			return true;
		}
		ServerData server = mc.getCurrentServer();
		return server != null && allowedServers.contains(server.ip.toLowerCase(Locale.ROOT));
	}

	public static String combatStatus() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return "Join a world to use combat modules";
		}
		if (mc.getSingleplayerServer() != null) {
			return "ACTIVE (singleplayer)";
		}
		return combatAllowed() ? "ACTIVE (allowed server)" : "LOCKED - run /bluescythexx allow on your own server";
	}

	private static int findHotbarSlot(Inventory inv, Predicate<ItemStack> test) {
		for (int i = 0; i < 9; i++) {
			if (test.test(inv.getItem(i))) {
				return i;
			}
		}
		return -1;
	}

	private static void selectItem(Inventory inv, Item item) {
		int slot = findHotbarSlot(inv, stack -> stack.is(item));
		if (slot >= 0) {
			inv.setSelectedSlot(slot);
		}
	}

	private static Path serversFile() {
		return FabricLoader.getInstance().getConfigDir().resolve("bluescythexx-servers.txt");
	}

	private static void loadAllowedServers() {
		try {
			Path file = serversFile();
			if (Files.exists(file)) {
				for (String line : Files.readAllLines(file)) {
					if (!line.isBlank()) {
						allowedServers.add(line.trim().toLowerCase(Locale.ROOT));
					}
				}
			}
		} catch (IOException ignored) {
		}
	}

	private static void saveAllowedServers() {
		try {
			Files.write(serversFile(), allowedServers);
		} catch (IOException ignored) {
		}
	}

	// ---- Rendering (based on Fabric's 1.21.11 "Rendering in the World" guide) ----

	private void renderSpawners(WorldRenderContext context) {
		if (!enabled || detected.isEmpty()) {
			return;
		}

		List<Detected> visible = new ArrayList<>();
		for (Detected d : detected) {
			if (d.type().enabled) {
				visible.add(d);
			}
		}
		if (visible.isEmpty()) {
			return;
		}

		PoseStack matrices = context.matrices();
		Vec3 camera = context.worldState().cameraRenderState.pos;

		matrices.pushPose();
		matrices.translate(-camera.x, -camera.y, -camera.z);

		if (buffer == null) {
			buffer = new BufferBuilder(allocator, FILLED_THROUGH_WALLS.getVertexFormatMode(), FILLED_THROUGH_WALLS.getVertexFormat());
		}

		for (Detected d : visible) {
			BlockPos pos = d.pos();
			SpawnerType t = d.type();
			renderFilledBox(matrices.last().pose(), buffer,
					pos.getX(), pos.getY(), pos.getZ(),
					pos.getX() + 1f, pos.getY() + 1f, pos.getZ() + 1f,
					t.r, t.g, t.b, 0.4f);
		}

		matrices.popPose();

		drawFilledThroughWalls(Minecraft.getInstance(), FILLED_THROUGH_WALLS);
	}

	private void renderFilledBox(Matrix4fc m, BufferBuilder buffer, float minX, float minY, float minZ, float maxX, float maxY, float maxZ, float r, float g, float b, float a) {
		// Front
		buffer.addVertex(m, minX, minY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, minY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, maxY, maxZ).setColor(r, g, b, a);
		// Back
		buffer.addVertex(m, maxX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, maxY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, minZ).setColor(r, g, b, a);
		// Left
		buffer.addVertex(m, minX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, minY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, maxY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, maxY, minZ).setColor(r, g, b, a);
		// Right
		buffer.addVertex(m, maxX, minY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, maxZ).setColor(r, g, b, a);
		// Top
		buffer.addVertex(m, minX, maxY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, maxY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, maxY, minZ).setColor(r, g, b, a);
		// Bottom
		buffer.addVertex(m, minX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, minY, minZ).setColor(r, g, b, a);
		buffer.addVertex(m, maxX, minY, maxZ).setColor(r, g, b, a);
		buffer.addVertex(m, minX, minY, maxZ).setColor(r, g, b, a);
	}

	private void drawFilledThroughWalls(Minecraft client, RenderPipeline pipeline) {
		MeshData builtBuffer = buffer.buildOrThrow();
		MeshData.DrawState drawParameters = builtBuffer.drawState();
		VertexFormat format = drawParameters.format();

		GpuBuffer vertices = upload(drawParameters, format, builtBuffer);

		draw(client, pipeline, builtBuffer, drawParameters, vertices, format);

		vertexBuffer.rotate();
		buffer = null;
	}

	private GpuBuffer upload(MeshData.DrawState drawParameters, VertexFormat format, MeshData builtBuffer) {
		int vertexBufferSize = drawParameters.vertexCount() * format.getVertexSize();

		if (vertexBuffer == null || vertexBuffer.size() < vertexBufferSize) {
			if (vertexBuffer != null) {
				vertexBuffer.close();
			}
			vertexBuffer = new MappableRingBuffer(() -> MOD_ID + " spawner esp", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_MAP_WRITE, vertexBufferSize);
		}

		CommandEncoder commandEncoder = RenderSystem.getDevice().createCommandEncoder();

		try (GpuBuffer.MappedView mappedView = commandEncoder.mapBuffer(vertexBuffer.currentBuffer().slice(0, builtBuffer.vertexBuffer().remaining()), false, true)) {
			MemoryUtil.memCopy(builtBuffer.vertexBuffer(), mappedView.data());
		}

		return vertexBuffer.currentBuffer();
	}

	private static void draw(Minecraft client, RenderPipeline pipeline, MeshData builtBuffer, MeshData.DrawState drawParameters, GpuBuffer vertices, VertexFormat format) {
		GpuBuffer indices;
		VertexFormat.IndexType indexType;

		if (pipeline.getVertexFormatMode() == VertexFormat.Mode.QUADS) {
			builtBuffer.sortQuads(allocator, RenderSystem.getProjectionType().vertexSorting());
			indices = pipeline.getVertexFormat().uploadImmediateIndexBuffer(builtBuffer.indexBuffer());
			indexType = builtBuffer.drawState().indexType();
		} else {
			RenderSystem.AutoStorageIndexBuffer shapeIndexBuffer = RenderSystem.getSequentialBuffer(pipeline.getVertexFormatMode());
			indices = shapeIndexBuffer.getBuffer(drawParameters.indexCount());
			indexType = shapeIndexBuffer.type();
		}

		GpuBufferSlice dynamicTransforms = RenderSystem.getDynamicUniforms()
				.writeTransform(RenderSystem.getModelViewMatrix(), COLOR_MODULATOR, MODEL_OFFSET, TEXTURE_MATRIX);
		try (RenderPass renderPass = RenderSystem.getDevice()
				.createCommandEncoder()
				.createRenderPass(() -> MOD_ID + " spawner esp rendering", client.getMainRenderTarget().getColorTextureView(), OptionalInt.empty(), client.getMainRenderTarget().getDepthTextureView(), OptionalDouble.empty())) {
			renderPass.setPipeline(pipeline);

			RenderSystem.bindDefaultUniforms(renderPass);
			renderPass.setUniform("DynamicTransforms", dynamicTransforms);

			renderPass.setVertexBuffer(0, vertices);
			renderPass.setIndexBuffer(indices, indexType);

			renderPass.drawIndexed(0 / format.getVertexSize(), 0, drawParameters.indexCount(), 1);
		}

		builtBuffer.close();
	}

	private void close() {
		allocator.close();
		if (vertexBuffer != null) {
			vertexBuffer.close();
			vertexBuffer = null;
		}
	}
}
