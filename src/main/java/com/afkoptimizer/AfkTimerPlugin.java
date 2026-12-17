package com.afkoptimizer;

import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameTick;
import net.runelite.client.Notifier;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.overlay.OverlayManager;

@PluginDescriptor(
		name = "AFK Optimizer Timer",
		description = "Overlay de pantalla completa al 80% con countdown, espacios libres y campana"
)
public class AfkTimerPlugin extends Plugin
{
	@Inject
	private Client client;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private AfkTimerOverlay overlay;

	@Inject
	private Notifier notifier;

	private static final int SOUND_BELL = 2655;

	// Animaciones de tiempo fijo por acción (en ticks)
	private static final Map<Integer, Integer> SKILLING_ANIM_TICKS = Map.ofEntries(
			// Fletching
			Map.entry(6688, 2),  // Bowstring Yew longbow
			Map.entry(6684, 2),  // Bowstring Magic longbow
			Map.entry(6678, 2),  // Bowstring Shortbow
			Map.entry(6679, 2),  // Bowstring Longbow
			Map.entry(1248, 3),  // Cortar logs
			// Crafting
			Map.entry(887, 2),   // Cortar gemas (Rubies / general)
			Map.entry(886, 2),   // Cortar gemas (Sapphire/Emerald)
			Map.entry(888, 2),   // Cortar gemas (Diamond)
			Map.entry(884, 3),   // Glassblowing
			Map.entry(7531, 2),  // Battlestaff
			Map.entry(1249, 3),  // D'hide / Leather items
			// Smithing
			Map.entry(8911, 5),  // Anvil (Mithril / general con martillo)
			Map.entry(898, 5),   // Anvil estándar
			// Herblore
			Map.entry(363, 2),   // Hacer pociones
			// Firemaking
			Map.entry(897, 4),   // Bonfire
			// Sailing (Limpiar salvage en mesa)
			Map.entry(13599, 4)  // Cleaning salvage
	);

	// Animaciones de recolección aleatoria (muestran espacios libres hasta llenar inventario)
	private static final Set<Integer> GATHERING_ANIMS = Set.of(
			623,    // Fishing: Anglerfish
			1193,   // Fishing: Karambwan (spot estándar)
			13576,  // Sailing: Salvaging hook (fase 1)
			13577   // Sailing: Salvaging hook (fase 2)
	);

	private static final WorldPoint ZMI_ALTAR_POINT = new WorldPoint(3058, 5579, 0);

	private int ticksRemaining = 0;
	private int freeSlotsRemaining = -1;
	private boolean gatheringMode = false;
	private int lastItemCheckCount = -1;
	private int ticksSinceLastAction = 0;
	private boolean wasActive = false;
	private WorldPoint lastPlayerLoc = null;

	@Override
	protected void startUp()
	{
		overlayManager.add(overlay);
	}

	@Override
	protected void shutDown()
	{
		overlayManager.remove(overlay);
		resetState();
	}

	private void resetState()
	{
		ticksRemaining = 0;
		freeSlotsRemaining = -1;
		gatheringMode = false;
		wasActive = false;
		ticksSinceLastAction = 0;
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (client.getLocalPlayer() == null)
		{
			return;
		}

		WorldPoint playerLoc = client.getLocalPlayer().getWorldLocation();
		int currentAnim = client.getLocalPlayer().getAnimation();
		int freeSlots = 28 - getUsedInventorySlots();

		// 1. MODO ZMI (Ourania Altar): Corriendo hacia el altar
		if (playerLoc.getRegionID() == 12119)
		{
			int distToAltar = playerLoc.distanceTo(ZMI_ALTAR_POINT);
			boolean actuallyMoved = lastPlayerLoc != null && !playerLoc.equals(lastPlayerLoc);

			if (actuallyMoved && distToAltar > 2 && distToAltar < 85)
			{
				gatheringMode = false;
				int speed = client.getVarpValue(173) == 1 ? 2 : 1;
				// Multiplicamos por 1.15 para compensar las curvas del pasillo de ZMI
				ticksRemaining = (int) Math.ceil((distToAltar * 1.15) / speed);
				ticksSinceLastAction = 0;
				wasActive = true;
				lastPlayerLoc = playerLoc;
				return;
			}
			else if (!actuallyMoved && wasActive && currentAnim == -1)
			{
				ticksSinceLastAction++;
				if (ticksSinceLastAction >= 2)
				{
					ticksRemaining = 0;
					triggerCompletionIfNeeded();
				}
				lastPlayerLoc = playerLoc;
				return;
			}
		}
		lastPlayerLoc = playerLoc;

		// 2. MODO RECOLECCIÓN (Anglerfish, Karambwan, Sailing Salvaging)
		if (GATHERING_ANIMS.contains(currentAnim))
		{
			gatheringMode = true;
			freeSlotsRemaining = freeSlots;
			ticksSinceLastAction = 0;

			if (freeSlots > 0)
			{
				wasActive = true;
			}
			else
			{
				// Inventario lleno -> terminar y tocar campana
				gatheringMode = false;
				triggerCompletionIfNeeded();
			}
			return;
		}
		else if (gatheringMode)
		{
			ticksSinceLastAction++;
			freeSlotsRemaining = freeSlots;

			// Si el inventario se llenó o llevas 5 ticks sin animar (se movió el spot/naufragio)
			if (freeSlots <= 0 || ticksSinceLastAction > 5)
			{
				gatheringMode = false;
				triggerCompletionIfNeeded();
			}
			return;
		}

		// 3. MODO SKILLING AFK (Tiempo fijo por material restante)
		if (SKILLING_ANIM_TICKS.containsKey(currentAnim))
		{
			gatheringMode = false;
			int ticksPerAction = SKILLING_ANIM_TICKS.get(currentAnim);
			int remainingCrafts = calculateRemainingCrafts(currentAnim);

			ticksRemaining = remainingCrafts * ticksPerAction;
			ticksSinceLastAction = 0;
			lastItemCheckCount = remainingCrafts;

			if (ticksRemaining > 0)
			{
				wasActive = true;
			}
		}
		else if (ticksRemaining > 0)
		{
			ticksRemaining--;
			ticksSinceLastAction++;

			int currentCrafts = getCurrentTrackableCount();
			if (ticksSinceLastAction > 6 && currentCrafts == lastItemCheckCount)
			{
				ticksRemaining = 0;
			}
			lastItemCheckCount = currentCrafts;
		}

		triggerCompletionIfNeeded();
	}

	private void triggerCompletionIfNeeded()
	{
		if (wasActive && ticksRemaining <= 0 && !gatheringMode)
		{
			wasActive = false;
			client.playSoundEffect(SOUND_BELL);
			notifier.notify("¡Acción AFK terminada!");
		}
	}

	private int calculateRemainingCrafts(int animId)
	{
		switch (animId)
		{
			case 6688:
			case 6684:
			case 6678:
			case 6679:
				return countItemsByNameContains("(u)");
			case 363: // Herblore: cuenta solo pociones sin terminar "(unf)"
				int unf = countItemsByNameContains("(unf)");
				return unf > 0 ? unf : (getUsedInventorySlots() / 2);
			case 887:
			case 886:
			case 888: // Gemas: cuenta gemas "Uncut"
				int uncut = countItemsByNameContains("uncut");
				return uncut > 0 ? uncut : Math.max(0, getUsedInventorySlots() - 1);
			case 8911:
			case 898: // Smithing: cuenta barras (" bar") y divide entre 5 (platebody)
				int bars = countItemsByNameContains(" bar");
				return bars > 0 ? (bars / 5) : 0;
			case 1249: // Crafting D'hide: cuenta cueros ("leather") y divide entre 3 (body)
				int hides = countItemsByNameContains("leather");
				return hides > 0 ? (hides / 3) : 0;
			case 13599: // Sailing: limpiar salvage en mesa
				int salvage = countItemsByNameContains("salvage");
				return salvage > 0 ? salvage : getUsedInventorySlots();
			case 884: // Glassblowing: cuenta "Molten glass"
				int glass = countItemsByNameContains("molten glass");
				return glass > 0 ? glass : Math.max(0, getUsedInventorySlots() - 1);
			case 7531: // Battlestaff
				return countItemsByNameContains("battlestaff");
			default:
				return getUsedInventorySlots();
		}
	}

	private int getCurrentTrackableCount()
	{
		return getUsedInventorySlots() + countItemsByNameContains("(u)") + countItemsByNameContains("(unf)");
	}

	private int countItemsByNameContains(String text)
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INVENTORY);
		if (inv == null)
		{
			return 0;
		}
		int count = 0;
		for (Item item : inv.getItems())
		{
			if (item.getId() != -1)
			{
				String name = client.getItemDefinition(item.getId()).getName();
				if (name != null && name.toLowerCase().contains(text.toLowerCase()))
				{
					count++;
				}
			}
		}
		return count;
	}

	private int getUsedInventorySlots()
	{
		ItemContainer inv = client.getItemContainer(InventoryID.INVENTORY);
		if (inv == null)
		{
			return 0;
		}
		int count = 0;
		for (Item item : inv.getItems())
		{
			if (item.getId() != -1)
			{
				count++;
			}
		}
		return count;
	}

	public String getOverlayText()
	{
		if (gatheringMode && freeSlotsRemaining > 0)
		{
			return freeSlotsRemaining + " libres";
		}
		if (ticksRemaining > 0)
		{
			return String.format("%.1fs", ticksRemaining * 0.6);
		}
		return null;
	}

	public boolean isAlmostDone()
	{
		if (gatheringMode)
		{
			return freeSlotsRemaining <= 2;
		}
		return ticksRemaining > 0 && ticksRemaining <= 5;
	}
}
