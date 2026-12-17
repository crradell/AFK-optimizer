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
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetID;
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

	private static final Set<Integer> BOWSTRING_ANIMS = Set.of(
			6678, 6679, 6680, 6681, 6685, // Shortbows (Oak -> Magic)
			6682, 6683, 6684, 6688, 6689  // Longbows (Oak -> Magic)
	);

	private static final Set<Integer> GEM_CUTTING_ANIMS = Set.of(
			886, 887, 888, 889, 890, 2717 // Diamond, Ruby, Sapphire, Emerald, Dragonstone, Onyx
	);

	// Animaciones de tiempo fijo por acción (en ticks)
	private static final Map<Integer, Integer> SKILLING_ANIM_TICKS = Map.ofEntries(
			// Fletching (Bowstrings)
			Map.entry(6678, 2), Map.entry(6679, 2), Map.entry(6680, 2), Map.entry(6681, 2), Map.entry(6685, 2),
			Map.entry(6682, 2), Map.entry(6683, 2), Map.entry(6684, 2), Map.entry(6688, 2), Map.entry(6689, 2),
			Map.entry(1248, 3),  // Fletching: Cortar logs
			// Crafting (Gemas)
			Map.entry(886, 2), Map.entry(887, 2), Map.entry(888, 2),
			Map.entry(889, 2), Map.entry(890, 2), Map.entry(2717, 2),
			// Crafting (Otros)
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
			622,    // Fishing: Barbarian / Heavy rod
			623,    // Fishing: Anglerfish / Rod estándar
			1193,   // Fishing: Karambwan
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
	private int bankCloseCooldown = 0;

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
		bankCloseCooldown = 0;
	}

	private void resetState()
	{
		ticksRemaining = 0;
		freeSlotsRemaining = -1;
		gatheringMode = false;
		wasActive = false;
		ticksSinceLastAction = 0;
	}

	private boolean isBankOpen()
	{
		Widget bankWidget = client.getWidget(WidgetID.BANK_GROUP_ID, 0);
		Widget depositBoxWidget = client.getWidget(WidgetID.DEPOSIT_BOX_GROUP_ID, 0);
		return (bankWidget != null && !bankWidget.isHidden())
				|| (depositBoxWidget != null && !depositBoxWidget.isHidden());
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		if (client.getLocalPlayer() == null)
		{
			return;
		}

		if (isBankOpen())
		{
			resetState();
			bankCloseCooldown = 2;
			lastPlayerLoc = client.getLocalPlayer().getWorldLocation();
			return;
		}

		if (bankCloseCooldown > 0)
		{
			bankCloseCooldown--;
			lastPlayerLoc = client.getLocalPlayer().getWorldLocation();
			return;
		}

		WorldPoint playerLoc = client.getLocalPlayer().getWorldLocation();
		int currentAnim = client.getLocalPlayer().getAnimation();
		int freeSlots = 28 - getUsedInventorySlots();

		// 1. MODO ZMI (Ourania Altar)
		if (playerLoc.getRegionID() == 12119)
		{
			int distToAltar = playerLoc.distanceTo(ZMI_ALTAR_POINT);
			boolean actuallyMoved = lastPlayerLoc != null && !playerLoc.equals(lastPlayerLoc);

			if (actuallyMoved && distToAltar > 2 && distToAltar < 85)
			{
				gatheringMode = false;
				int speed = client.getVarpValue(173) == 1 ? 2 : 1;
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

		// 2. MODO RECOLECCIÓN (Anglerfish, Barbarian, Karambwan, Sailing Salvaging)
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
				gatheringMode = false;
				triggerCompletionIfNeeded();
			}
			return;
		}
		else if (gatheringMode)
		{
			ticksSinceLastAction++;
			freeSlotsRemaining = freeSlots;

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
		if (BOWSTRING_ANIMS.contains(animId))
		{
			return countItemsByNameContains("(u)");
		}
		if (GEM_CUTTING_ANIMS.contains(animId))
		{
			int uncut = countItemsByNameContains("uncut");
			return uncut > 0 ? uncut : Math.max(0, getUsedInventorySlots() - 1);
		}

		switch (animId)
		{
			case 363:
				int unf = countItemsByNameContains("(unf)");
				return unf > 0 ? unf : (getUsedInventorySlots() / 2);
			case 8911:
			case 898:
				int bars = countItemsByNameContains(" bar");
				return bars > 0 ? (bars / 5) : 0;
			case 1249:
				int hides = countItemsByNameContains("leather");
				return hides > 0 ? (hides / 3) : 0;
			case 13599:
				int salvage = countItemsByNameContains("salvage");
				return salvage > 0 ? salvage : getUsedInventorySlots();
			case 884:
				int glass = countItemsByNameContains("molten glass");
				return glass > 0 ? glass : Math.max(0, getUsedInventorySlots() - 1);
			case 7531:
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
