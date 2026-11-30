package com.example.universalmod;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Система ценности. Предмету (в том числе серверному: своё имя, своя текстура/модель) назначается уровень
 * ценности 1–5 и слот (1–9 хотбара или вторая рука). Когда открыт сундук (или по кнопке ★ / клавише),
 * в слот перекладывается самый ценный подходящий предмет, а менее ценный уходит на его место.
 * Перекладка — одним обменом (как клавиша-цифра над слотом). Не вышло за N попыток — делается «руками»:
 * курсор мыши сам едет к слоту, берёт, кладёт и возвращается на место.
 */
public class ValueSystem {
    public static final int OFFHAND = 40;
    public static final int MAX_TIER = 5;
    public static final int[] TIER_COLORS = {0xFF9AA4AE, 0xFF5BD38A, 0xFF56A8F5, 0xFFB57BEE, 0xFFF2C94C, 0xFFFF5A5A};
    public static final String[] TIER_NAMES = {"—", "Обычная", "Хорошая", "Редкая", "Эпическая", "Легендарная"};

    public static class Rule {
        public String item = "";
        public String name = "";   // своё имя предмета ("" — без имени)
        public String model = "";  // модель/текстура (серверные предметы)
        public String cmd = "";    // custom_model_data
        public boolean exact = true; // true — только именно такой (имя+модель), false — любой с таким id
        public int tier = 1;
        public int slot = 0;       // 0–8 хотбар, 40 — вторая рука
        public boolean enabled = true;
        public String label = "";  // как показывать в меню
        public List<String> ench = new ArrayList<>(); // зачарования правила: "minecraft:sharpness=5", по алфавиту
        public List<String> enchOff = new ArrayList<>(); // id зачарований, которые выключены (не важны)
        public int enchMode = 0;   // 0 — зачарования не важны, 1 — уровень точно такой, 2 — уровень не ниже
        public String potion = ""; // зелье (minecraft:strength...), "" — не важно
        public String kind = "";   // категория вместо id: sword, axe, spear, bow, food ("" — по id)
        public String metric = ""; // чем мерить лучшее в категории: sharp, saturation, power, lunge
        public int minMat = 0;     // для категорий: не хуже материала (3 — железо, 4 — алмаз, 5 — незерит)
        public boolean unique = false; // в нескольких таких слотах не класть одинаковые предметы
        public boolean preset = false;
    }

    public static List<Rule> rules = new ArrayList<>();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("universal_mod_values.json");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type TYPE = new TypeToken<List<Rule>>() {}.getType();

    public static KeyBinding markKey, takeKey;

    // ---------- Файл ----------

    public static void load() {
        if (!Files.exists(FILE)) return;
        try (Reader r = Files.newBufferedReader(FILE)) {
            List<Rule> l = GSON.fromJson(r, TYPE);
            if (l != null) {
                for (Rule x : l) {
                    if (x.item == null) x.item = "";
                    if (x.name == null) x.name = "";
                    if (x.model == null) x.model = "";
                    if (x.cmd == null) x.cmd = "";
                    if (x.label == null) x.label = "";
                    if (x.ench == null) x.ench = new ArrayList<>();
                    if (x.enchOff == null) x.enchOff = new ArrayList<>();
                    if (x.potion == null) x.potion = "";
                    if (x.kind == null) x.kind = "";
                    if (x.metric == null) x.metric = "";
                    x.enchMode = Math.max(0, Math.min(2, x.enchMode));
                    x.tier = Math.max(1, Math.min(MAX_TIER, x.tier));
                }
                rules = l;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void save() {
        try {
            Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) {
                GSON.toJson(rules, TYPE, w);
            }
            Files.move(tmp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // ---------- Сравнение предметов ----------

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    public static String itemId(ItemStack st) {
        return Registries.ITEM.getId(st.getItem()).toString();
    }

    public static String nameOf(ItemStack st) {
        Text t = st.get(DataComponentTypes.CUSTOM_NAME);
        return t == null ? "" : t.getString();
    }

    public static String modelOf(ItemStack st) {
        String m = str(st.get(DataComponentTypes.ITEM_MODEL));
        return m.equals(itemId(st)) ? "" : m; // стандартная модель = id предмета
    }

    public static String cmdOf(ItemStack st) {
        return str(st.get(DataComponentTypes.CUSTOM_MODEL_DATA));
    }

    /** Зачарования предмета (и обычные, и в книге): "id=уровень", по алфавиту. */
    public static List<String> enchOf(ItemStack st) {
        List<String> res = new ArrayList<>();
        try {
            addEnch(res, st.get(DataComponentTypes.ENCHANTMENTS));
            addEnch(res, st.get(DataComponentTypes.STORED_ENCHANTMENTS));
        } catch (Throwable ignored) {
        }
        Collections.sort(res);
        return res;
    }

    private static void addEnch(List<String> out, ItemEnchantmentsComponent c) {
        if (c == null || c.isEmpty()) return;
        for (RegistryEntry<Enchantment> e : c.getEnchantments()) {
            String id = e.getKey().map(k -> k.getValue().toString()).orElse(null);
            if (id != null) out.add(id + "=" + c.getLevel(e));
        }
    }

    private static Map<String, Integer> enchMap(List<String> l) {
        Map<String, Integer> m = new HashMap<>();
        for (String e : l) {
            int i = e.lastIndexOf('=');
            if (i <= 0) continue;
            try {
                m.put(e.substring(0, i), Integer.parseInt(e.substring(i + 1)));
            } catch (NumberFormatException ignored) {
            }
        }
        return m;
    }

    public static String enchId(String entry) {
        int i = entry.lastIndexOf('=');
        return i <= 0 ? entry : entry.substring(0, i);
    }

    public static int enchLevel(String entry) {
        int i = entry.lastIndexOf('=');
        try {
            return i <= 0 ? 1 : Integer.parseInt(entry.substring(i + 1));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    /** Зачарования правила, которые сейчас важны (не выключены). */
    public static List<String> activeEnch(Rule r) {
        List<String> l = new ArrayList<>();
        for (String e : r.ench) if (!r.enchOff.contains(enchId(e))) l.add(e);
        return l;
    }

    /** Подходят ли зачарования предмета под правило. Лишние зачарования на предмете не мешают. */
    private static boolean enchOk(Rule r, ItemStack st) {
        if (r.enchMode == 0) return true;
        List<String> need = activeEnch(r);
        if (need.isEmpty()) return true;
        Map<String, Integer> h = enchMap(enchOf(st));
        for (String e : need) {
            Integer lv = h.get(enchId(e));
            if (lv == null) return false;
            if (r.enchMode == 1 ? lv != enchLevel(e) : lv < enchLevel(e)) return false;
        }
        return true;
    }

    /** Читаемый список зачарований: «Острота V, Прочность III». */
    public static String enchText(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (String e : l) {
            int i = e.lastIndexOf('=');
            if (i <= 0) continue;
            String id = e.substring(0, i), lv = e.substring(i + 1);
            int c = id.indexOf(':');
            String ns = c < 0 ? "minecraft" : id.substring(0, c), path = c < 0 ? id : id.substring(c + 1);
            String name = Text.translatable("enchantment." + ns + "." + path.replace('/', '.')).getString();
            String lvl = Text.translatable("enchantment.level." + lv).getString();
            if (lvl.startsWith("enchantment.level.")) lvl = lv;
            if (sb.length() > 0) sb.append(", ");
            sb.append(name).append(' ').append(lvl);
        }
        return sb.toString();
    }

    // ---------- Категории и оценка ----------

    private static String pathOf(ItemStack st) {
        String id = itemId(st);
        int c = id.indexOf(':');
        return c < 0 ? id : id.substring(c + 1);
    }

    private static final Set<String> BAD_FOOD = Set.of("golden_apple", "enchanted_golden_apple", "rotten_flesh", "spider_eye",
            "pufferfish", "poisonous_potato", "chorus_fruit", "suspicious_stew");

    private static boolean kindMatch(String kind, ItemStack st) {
        String p = pathOf(st);
        return switch (kind) {
            case "sword" -> p.endsWith("_sword");
            case "axe" -> p.endsWith("_axe");
            case "spear" -> p.endsWith("_spear");
            case "bow" -> p.equals("bow");
            case "arrow" -> p.equals("arrow") || p.equals("spectral_arrow") || p.equals("tipped_arrow");
            case "helmet" -> p.endsWith("_helmet");
            case "chestplate" -> p.endsWith("_chestplate");
            case "leggings" -> p.endsWith("_leggings");
            case "boots" -> p.endsWith("_boots");
            case "food" -> st.get(DataComponentTypes.FOOD) != null && !BAD_FOOD.contains(p);
            default -> false;
        };
    }

    /** Материал: 0 дерево … 5 незерит. */
    private static int material(ItemStack st) {
        String p = pathOf(st);
        if (p.startsWith("netherite_")) return 5;
        if (p.startsWith("diamond_")) return 4;
        if (p.startsWith("iron_")) return 3;
        if (p.startsWith("stone_") || p.startsWith("copper_")) return 2;
        if (p.startsWith("golden_")) return 1;
        return 0;
    }

    private static String potionOf(ItemStack st) {
        try {
            PotionContentsComponent c = st.get(DataComponentTypes.POTION_CONTENTS);
            if (c == null) return "";
            return c.potion().flatMap(e -> e.getKey()).map(k -> k.getValue().toString()).orElse("");
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean isHarmfulPotion(String id) {
        for (String bad : new String[]{"poison", "harming", "slowness", "weakness", "turtle_master", "infestation", "oozing", "weaving", "wind_charging"}) {
            if (id.contains(bad)) return true;
        }
        return false;
    }

    private static int lvl(Map<String, Integer> m, String id) {
        return Math.min(90, m.getOrDefault(id, 0));
    }

    /** Чем лучше предмет внутри категории (всегда меньше 10000). */
    private static int metric(String m, ItemStack st) {
        switch (m) {
            case "sharp":
                return lvl(enchMap(enchOf(st)), "minecraft:sharpness") * 100 + material(st) * 10;
            case "lunge":
                return lvl(enchMap(enchOf(st)), "minecraft:lunge") * 100 + material(st) * 10;
            case "power": {
                Map<String, Integer> e = enchMap(enchOf(st));
                return lvl(e, "minecraft:power") * 10 + (e.containsKey("minecraft:infinity") ? 1 : 0);
            }
            case "arrow": { // с эффектом лучше всего (вредный — ещё лучше), потом спектральные, потом обычные
                String p = pathOf(st);
                if (p.equals("tipped_arrow")) return isHarmfulPotion(potionOf(st)) ? 400 : 300;
                return p.equals("spectral_arrow") ? 200 : 100;
            }
            case "armor": {
                String p = pathOf(st);
                for (String suf : ARMOR_SUFFIX) if (p.endsWith(suf)) return Math.max(0, armorScore(st, suf));
                return 0;
            }
            case "saturation": {
                FoodComponent f = st.get(DataComponentTypes.FOOD);
                if (f == null) return 0;
                return Math.min(9000, (int) (f.saturation() * 10) * 10 + f.nutrition());
            }
            default:
                return 0;
        }
    }

    public static boolean matches(Rule r, ItemStack st) {
        if (!r.enabled || st.isEmpty()) return false;
        if (r.kind.isEmpty() ? !r.item.equals(itemId(st)) : !kindMatch(r.kind, st)) return false;
        if (!r.kind.isEmpty() && r.minMat > 0 && material(st) < r.minMat) return false;
        if (!r.potion.isEmpty() && !r.potion.equals(potionOf(st))) return false;
        // оружие и броня «по уровню зачарования» без единого зачарования не нужны
        if (ClickerConfig.valueNeedEnch && !r.kind.isEmpty() && (r.metric.equals("sharp") || r.metric.equals("power")
                || r.metric.equals("lunge") || r.metric.equals("armor")) && enchOf(st).isEmpty()) return false;
        if (r.kind.isEmpty() && r.exact && !(r.name.equals(nameOf(st)) && r.model.equals(modelOf(st)) && r.cmd.equals(cmdOf(st)))) return false;
        return enchOk(r, st);
    }

    /**
     * Уровень правила с учётом зачарований: у правил «по остроте / силе / защите / рывку» (стандартный набор)
     * чем выше уровень зачарования на предмете, тем выше ценность (до {@link #MAX_TIER}).
     */
    public static int effTier(Rule r, ItemStack st) {
        if (r.metric.isEmpty() || st.isEmpty()) return r.tier;
        Map<String, Integer> e = enchMap(enchOf(st));
        int bonus;
        switch (r.metric) {
            case "sharp": {
                int l = lvl(e, "minecraft:sharpness");
                bonus = l >= 5 ? 3 : l == 4 ? 2 : l >= 2 ? 1 : 0;
                break;
            }
            case "power": {
                int l = lvl(e, "minecraft:power");
                bonus = l >= 5 ? 3 : l == 4 ? 2 : l >= 2 ? 1 : 0;
                break;
            }
            case "lunge": {
                int l = lvl(e, "minecraft:lunge");
                bonus = l >= 3 ? 2 : l >= 2 ? 1 : 0;
                break;
            }
            case "armor": {
                int epf = lvl(e, "minecraft:protection") + 2 * (lvl(e, "minecraft:fire_protection")
                        + lvl(e, "minecraft:blast_protection") + lvl(e, "minecraft:projectile_protection"));
                bonus = epf >= 12 ? 3 : epf >= 8 ? 2 : epf >= 4 ? 1 : 0;
                break;
            }
            default:
                bonus = 0;
        }
        return Math.min(MAX_TIER, r.tier + bonus);
    }

    private static int score(Rule r, ItemStack st) {
        return effTier(r, st) * 10000 + (r.metric.isEmpty() ? 0 : metric(r.metric, st));
    }

    /** Оценка предмета для данного слота (0 — не ценный). Чем больше, тем ценнее. */
    public static int tier(ItemStack st, int slot) {
        if (!ClickerConfig.valueOn) return 0;
        int t = 0;
        for (Rule r : rules) {
            if (r.slot != slot || !matches(r, st)) continue;
            int sc = score(r, st);
            if (sc > t) t = sc;
        }
        return t;
    }

    /** Самое ценное правило для предмета (для значка и подсказки). */
    public static Rule best(ItemStack st) {
        if (!ClickerConfig.valueOn || st.isEmpty() || rules.isEmpty()) return null;
        Rule b = null;
        int bt = -1;
        for (Rule r : rules) {
            if (!matches(r, st)) continue;
            int t = effTier(r, st);
            if (t > bt) {
                b = r;
                bt = t;
            }
        }
        return b;
    }

    public static String slotName(int slot) {
        return slot == OFFHAND ? I18n.t("вторая рука") : I18n.t("слот ") + (slot + 1);
    }

    // ---------- Отметка: наведите на предмет, клавиша, потом цифра ----------

    private static ItemStack marking = ItemStack.EMPTY;
    public static long markingSince = 0;

    public static void register() {
        boolean first = !Files.exists(FILE);
        load();
        if (first) {
            applyPreset();
            save();
        }
        ItemTooltipCallback.EVENT.register((stack, context, type, lines) -> {
            Rule r = best(stack);
            if (r == null) return;
            lines.add(Text.literal("★ " + I18n.t(TIER_NAMES[r.tier]) + " (" + r.tier + ") → " + slotName(r.slot) + enchSuffix(r))
                    .styled(s -> s.withColor(TIER_COLORS[r.tier] & 0xFFFFFF)));
        });
    }

    private static boolean isKey(KeyBinding kb, KeyInput input) {
        if (kb == null || kb.isUnbound()) return false;
        return KeyBindingHelper.getBoundKeyOf(kb).equals(InputUtil.fromKeyCode(input));
    }

    /** Нажатие клавиши в окне инвентаря/сундука. true — съели нажатие. */
    public static boolean onKey(HandledScreen<?> screen, Slot focused, KeyInput input) {
        if (!ClickerConfig.valueOn) return false;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!marking.isEmpty()) {
            int k = input.key();
            int slot = -1;
            if (k >= GLFW.GLFW_KEY_1 && k <= GLFW.GLFW_KEY_9) slot = k - GLFW.GLFW_KEY_1;
            else if (k == GLFW.GLFW_KEY_F || isKey(mc.options.swapHandsKey, input)) slot = OFFHAND;
            if (k == GLFW.GLFW_KEY_ESCAPE || k == GLFW.GLFW_KEY_BACKSPACE) {
                marking = ItemStack.EMPTY;
                say(mc, I18n.t("Отметка отменена"));
                return true;
            }
            if (slot < 0) return true;
            assign(mc, marking, slot);
            marking = ItemStack.EMPTY;
            return true;
        }
        if (isKey(markKey, input)) {
            if (focused == null || !focused.hasStack()) {
                say(mc, I18n.t("Наведите курсор на предмет"));
                return true;
            }
            marking = focused.getStack().copy();
            markingSince = System.currentTimeMillis();
            say(mc, I18n.t("Теперь цифра 1–9 — слот, F — вторая рука, Esc — отмена"));
            return true;
        }
        if (isKey(takeKey, input)) {
            start(mc, true);
            return true;
        }
        return false;
    }

    /** Клавиша отметки вне инвентаря: предмет в руке становится ценным для своего же слота (ещё раз — уровень выше). */
    public static void markHand(MinecraftClient mc) {
        if (mc.player == null) return;
        if (!ClickerConfig.valueOn) {
            say(mc, I18n.t("Ценность выключена"));
            return;
        }
        ItemStack st = mc.player.getMainHandStack();
        if (st.isEmpty() && !mc.player.getOffHandStack().isEmpty()) {
            assign(mc, mc.player.getOffHandStack(), OFFHAND);
            return;
        }
        if (st.isEmpty()) {
            say(mc, I18n.t("Возьмите предмет в руку или отметьте его в инвентаре"));
            return;
        }
        assign(mc, st, mc.player.getInventory().getSelectedSlot());
    }

    public static boolean isMarking() {
        return !marking.isEmpty();
    }

    public static ItemStack markingStack() {
        return marking;
    }

    /** Создать правило или поднять уровень, если такое уже есть для этого слота. */
    public static void assign(MinecraftClient mc, ItemStack st, int slot) {
        List<String> en = enchOf(st);
        for (Rule r : rules) {
            // то же самое правило: тот же предмет, имя, модель и те же зачарования
            if (r.slot == slot && r.kind.isEmpty() && r.exact && r.item.equals(itemId(st)) && r.potion.equals(potionOf(st)) && r.name.equals(nameOf(st))
                    && r.model.equals(modelOf(st)) && r.cmd.equals(cmdOf(st))
                    && (r.enchMode == 0 || activeEnch(r).isEmpty() ? r.ench.equals(en) : enchOk(r, st))) {
                r.tier = r.tier % MAX_TIER + 1;
                save();
                say(mc, label(r) + enchSuffix(r) + ": " + I18n.t(TIER_NAMES[r.tier]) + " (" + r.tier + ") → " + slotName(slot));
                return;
            }
        }
        Rule r = new Rule();
        r.item = itemId(st);
        r.name = nameOf(st);
        r.model = modelOf(st);
        r.cmd = cmdOf(st);
        r.potion = potionOf(st);
        r.slot = slot;
        r.tier = 1;
        r.ench = en;
        r.enchMode = en.isEmpty() ? 0 : 1; // зачарованный предмет — только с такими же зачарованиями
        for (Rule o : rules) if (o.slot == slot) r.tier = Math.max(r.tier, Math.min(MAX_TIER, o.tier + 1));
        r.label = st.getName().getString();
        rules.add(r);
        save();
        say(mc, label(r) + enchSuffix(r) + ": " + I18n.t(TIER_NAMES[r.tier]) + " (" + r.tier + ") → " + slotName(slot)
                + I18n.t(". Уровень можно поменять в меню ценности"));
    }

    private static String enchSuffix(Rule r) {
        List<String> a = activeEnch(r);
        return r.enchMode == 0 || a.isEmpty() ? "" : " [" + enchText(a) + (r.enchMode == 2 ? " ≥" : "") + "]";
    }

    public static String label(Rule r) {
        if (!r.label.isEmpty()) return r.label;
        return r.item;
    }

    private static void say(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal(s), true);
    }

    // ---------- Стандартный набор ----------

    private static void add(String item, String kind, String metric, String potion, int tier, int slot, String label) {
        Rule r = new Rule();
        r.item = "minecraft:" + item;
        r.kind = kind;
        r.metric = metric;
        r.potion = potion;
        r.exact = false;
        r.tier = tier;
        r.slot = slot;
        r.label = I18n.t(label);
        r.preset = true;
        rules.add(r);
    }

    /** Стандартный набор: заменяет все правила. */
    public static void applyPreset() {
        rules.clear();
        add("shield", "", "", "", 1, OFFHAND, "Щит");
        add("totem_of_undying", "", "", "", 2, OFFHAND, "Тотем бессмертия");
        add("iron_sword", "sword", "sharp", "", 1, 0, "Меч (от железа, лучшая острота)");
        minMat(3);
        enchs("sharpness", "unbreaking", "mending");
        add("iron_axe", "axe", "sharp", "", 1, 1, "Топор (от железа, лучшая острота)");
        minMat(3);
        enchs("sharpness", "unbreaking", "mending");
        add("wind_charge", "", "", "", 1, 2, "Заряд ветра");
        add("golden_apple", "", "", "", 1, 3, "Золотое яблоко");
        add("enchanted_golden_apple", "", "", "", 1, 4, "Зачарованное золотое яблоко");
        add("golden_carrot", "food", "saturation", "", 1, 5, "Еда (лучшая по насыщению)");
        add("potion", "", "", "minecraft:strong_strength", 3, 6, "Зелье силы II");
        add("potion", "", "", "minecraft:strength", 2, 6, "Зелье силы");
        add("potion", "", "", "minecraft:long_strength", 1, 6, "Зелье силы (долгое)");
        add("bow", "bow", "power", "", 1, 7, "Лук (лучшая сила)");
        enchs("power", "infinity", "unbreaking", "mending");
        add("iron_spear", "spear", "lunge", "", 1, 8, "Копьё с рывком (любое)");
        needEnch("minecraft:lunge", 1);
        // три клетки под стрелы: любые, но с эффектом лучше; в клетках разные виды
        for (int sl = 9; sl <= 11; sl++) {
            add("tipped_arrow", "arrow", "arrow", "", 1, sl, "Стрелы (с эффектом лучше)");
            rules.get(rules.size() - 1).unique = true;
        }
        // лучшая алмазная/незеритовая броня — в четырёх клетках рядом со стрелами
        add("diamond_helmet", "helmet", "armor", "", 1, 12, "Шлем (лучший)");
        minMat(4);
        enchs("protection", "unbreaking", "mending");
        add("diamond_chestplate", "chestplate", "armor", "", 1, 13, "Нагрудник (лучший)");
        minMat(4);
        enchs("protection", "unbreaking", "mending");
        add("diamond_leggings", "leggings", "armor", "", 1, 14, "Поножи (лучшие)");
        minMat(4);
        enchs("protection", "unbreaking", "mending");
        add("diamond_boots", "boots", "armor", "", 1, 15, "Ботинки (лучшие)");
        minMat(4);
        enchs("protection", "unbreaking", "mending");
    }

    private static void minMat(int m) {
        rules.get(rules.size() - 1).minMat = m;
    }

    /**
     * Зачарования стандартного правила: все включены и обязательны (уровень не ниже 1); выше уровень — ценнее.
     * Любое можно выключить в меню зачарований правила.
     */
    private static void enchs(String must, String... optional) {
        Rule r = rules.get(rules.size() - 1);
        List<String> l = new ArrayList<>();
        l.add("minecraft:" + must + "=1");
        for (String o : optional) {
            l.add("minecraft:" + o + "=1");
        }
        Collections.sort(l);
        r.ench = l;
        r.enchMode = 2; // не ниже
    }

    private static void needEnch(String id, int level) {
        Rule r = rules.get(rules.size() - 1);
        r.ench = new ArrayList<>(List.of(id + "=" + level));
        r.enchMode = 2; // не ниже
    }

    public static String kindDesc(Rule r) {
        String k = switch (r.kind) {
            case "sword" -> I18n.t("любой меч");
            case "axe" -> I18n.t("любой топор");
            case "spear" -> I18n.t("любое копьё");
            case "bow" -> I18n.t("любой лук");
            case "food" -> I18n.t("любая еда");
            case "helmet" -> I18n.t("любой шлем");
            case "chestplate" -> I18n.t("любой нагрудник");
            case "leggings" -> I18n.t("любые поножи");
            case "boots" -> I18n.t("любые ботинки");
            case "arrow" -> I18n.t("любые стрелы");
            default -> r.item;
        };
        if (r.minMat >= 5) k += I18n.t(" (незерит)");
        else if (r.minMat == 4) k += I18n.t(" (от алмаза)");
        else if (r.minMat == 3) k += I18n.t(" (от железа)");
        String m = switch (r.metric) {
            case "sharp" -> I18n.t(" — по остроте");
            case "lunge" -> I18n.t(" — по рывку");
            case "power" -> I18n.t(" — по силе");
            case "saturation" -> I18n.t(" — по насыщению");
            case "armor" -> I18n.t(" — по защите");
            case "arrow" -> I18n.t(" — с эффектом лучше");
            default -> "";
        };
        return k + m;
    }

    // ---------- Перекладка ----------

    private static ScreenHandler handler = null;
    private static int openTicks = 0;
    private static boolean autoDone = false;
    private static boolean armorDone = false;
    private static boolean junkDone = false;
    private static boolean running = false;
    private static int moves = 0;
    private static int cooldown = 0;

    // текущая операция
    private static int jobSource = -1, jobTarget = -1, jobTargetSlotId = -1, jobTier = 0, wait = 0;
    private static int jobCurTier = 0, jobCurCount = 0;
    private static boolean jobSilent = false, jobTopUp = false;
    private static int[] tries = new int[41];
    private static boolean[] prepped = new boolean[41];
    private static boolean prepJob = false;
    private static int jobFreeSlotId = -1;
    private static final Set<Integer> givenUp = new LinkedHashSet<>();

    // курсор
    private static int cursorStep = -1;
    private static double savedX, savedY;
    public static int screenX, screenY;

    // броня: очередь кликов {слот, 1 — начало группы}
    private static final List<int[]> armorQ = new ArrayList<>();
    // лишняя броня: очередь {откуда, куда (слот сундука) или −1 — выбросить}
    private static final List<int[]> junkQ = new ArrayList<>();
    private static int junkStep = 0;
    private static boolean junkMoved = false;

    /** Запуск перекладки (по кнопке/клавише или авто). */
    public static void start(MinecraftClient mc, boolean manual) {
        if (!ClickerConfig.valueOn) {
            if (manual) say(mc, I18n.t("Ценность выключена"));
            return;
        }
        if (rules.isEmpty()) {
            if (manual) say(mc, I18n.t("Нет ценных предметов: наведите на предмет и нажмите клавишу отметки"));
            return;
        }
        running = true;
        moves = 0;
        tries = new int[41];
        prepped = new boolean[41];
        prepJob = false;
        givenUp.clear();
        jobSource = -1;
        cursorStep = -1;
        if (manual) say(mc, I18n.t("Забираю ценное..."));
    }

    public static boolean isRunning() {
        return running;
    }

    private static boolean isUnique(int slot) {
        for (Rule r : rules) if (r.enabled && r.slot == slot && r.unique) return true;
        return false;
    }

    private static Set<Integer> targetSlots() {
        Set<Integer> targets = new LinkedHashSet<>();
        for (Rule r : rules) if (r.enabled) targets.add(r.slot);
        return targets;
    }

    public static void tick(MinecraftClient mc) {
        if (!ClickerConfig.valueOn) {
            if (cursorStep >= 0 && mc.player != null) restoreCursor(mc);
            running = false;
            marking = ItemStack.EMPTY;
            return;
        }
        ClientPlayerEntity p = mc.player;
        if (p == null || !(mc.currentScreen instanceof HandledScreen<?> hs) || mc.currentScreen instanceof CreativeInventoryScreen) {
            if (cursorStep >= 0) restoreCursor(mc);
            handler = null;
            running = false;
            marking = ItemStack.EMPTY;
            armorQ.clear();
            junkQ.clear();
            junkStep = 0;
            junkMoved = false;
            return;
        }
        ScreenHandler h = hs.getScreenHandler();
        if (h != handler) {
            handler = h;
            openTicks = 0;
            autoDone = false;
            armorDone = false;
            junkDone = false;
            running = false;
            armorQ.clear();
            junkQ.clear();
            junkStep = 0;
            junkMoved = false;
        }
        openTicks++;
        boolean container = h != p.playerScreenHandler;
        if (ClickerConfig.valueAuto && container && !autoDone && openTicks >= 4) {
            autoDone = true;
            start(mc, false);
        }
        if (ClickerConfig.valueArmor && !container && !armorDone && openTicks >= 4) {
            armorDone = true;
            planArmor(p, h);
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (!armorQ.isEmpty() && cursorStep < 0 && !running) {
            int[] c = armorQ.remove(0);
            if (c[1] == 1 && !h.getCursorStack().isEmpty()) { // в руке что-то есть — не рискуем
                armorQ.clear();
                return;
            }
            mc.interactionManager.clickSlot(h.syncId, c[0], 0, SlotActionType.PICKUP, p);
            cooldown = Math.max(1, ClickerConfig.valueDelay);
            return;
        }
        // лишняя броня (хуже лучшей): в сундук или на пол — курсором
        if (!junkDone && ClickerConfig.valueArmor && ClickerConfig.valueArmorJunk && !running && armorQ.isEmpty()
                && cursorStep < 0 && openTicks >= 8 && (armorDone || container)) {
            junkDone = true;
            planJunk(p, h, container);
        }
        if (!junkQ.isEmpty() && cursorStep < 0 && !running) {
            junkTick(mc, h);
            return;
        }
        if (!running) return;
        if (cursorStep >= 0) {
            cursorTick(mc, h);
            return;
        }
        if (jobSource >= 0) {
            if (--wait > 0) return;
            if (prepJob) { // освободили слот — теперь пересчитаем и положим нужное
                prepJob = false;
                jobSource = -1;
                cooldown = Math.max(0, ClickerConfig.valueDelay);
                return;
            }
            // проверка: встал ли предмет
            ItemStack now = p.getInventory().getStack(jobTarget);
            if (tier(now, jobTarget) >= jobTier) {
                prepped[jobTarget] = false;
                jobSource = -1;
                cooldown = Math.max(0, ClickerConfig.valueDelay);
                return;
            }
            tries[jobTarget]++;
            if (tries[jobTarget] > ClickerConfig.valueRetries) {
                if (ClickerConfig.valueCursor && jobTargetSlotId >= 0) {
                    jobFreeSlotId = isOwnSlot(h, p.getInventory(), jobSource) ? -1 : freeSlotId(h, p.getInventory());
                    jobSilent = false;
                    cursorStep = 0;
                } else {
                    givenUp.add(jobTarget);
                    jobSource = -1;
                }
                return;
            }
            jobSource = -1; // пересчитаем и попробуем ещё раз
        }
        if (moves >= 40 || !plan(mc, h)) {
            running = false;
            return;
        }
        moves++;
        if (jobSilent) { // слоты инвентаря и докладка стопок — только кликами, без мыши
            jobFreeSlotId = jobTopUp || isOwnSlot(h, p.getInventory(), jobSource) ? -1 : freeSlotId(h, p.getInventory());
            cursorStep = 0;
            return;
        }
        int button = jobTarget == OFFHAND ? 40 : jobTarget;
        // предмет из сундука: то, что стояло в слоте, уходит не в сундук, а в свободную клетку инвентаря
        if (!isOwnSlot(h, p.getInventory(), jobSource) && !p.getInventory().getStack(jobTarget).isEmpty() && !prepped[jobTarget]) {
            int free = freeSlotId(h, p.getInventory());
            if (free >= 0) {
                prepped[jobTarget] = true;
                prepJob = true;
                mc.interactionManager.clickSlot(h.syncId, free, button, SlotActionType.SWAP, p);
                wait = 4;
                return;
            }
        }
        mc.interactionManager.clickSlot(h.syncId, jobSource, button, SlotActionType.SWAP, p);
        wait = 4;
    }

    private static boolean isOwnSlot(ScreenHandler h, PlayerInventory inv, int slotId) {
        return slotId >= 0 && slotId < h.slots.size() && h.slots.get(slotId).inventory == inv;
    }

    private static int slotIdOf(ScreenHandler h, PlayerInventory inv, int index) {
        for (Slot q : h.slots) if (q.inventory == inv && q.getIndex() == index) return q.id;
        return -1;
    }

    /** Первая свободная клетка основного инвентаря (сверху, 9–35), кроме назначенных слотов. −1 — нет места. */
    private static int freeSlotId(ScreenHandler h, PlayerInventory inv) {
        Set<Integer> tg = targetSlots();
        for (int i = 9; i <= 35; i++) {
            if (tg.contains(i) || !inv.getStack(i).isEmpty()) continue;
            int id = slotIdOf(h, inv, i);
            if (id >= 0) return id;
        }
        return -1;
    }

    /** Найти одну лучшую перекладку. */
    private static boolean plan(MinecraftClient mc, ScreenHandler h) {
        PlayerInventory inv = mc.player.getInventory();
        Set<Integer> targets = targetSlots();
        int bestGain = 0;
        for (int t : targets) {
            if (givenUp.contains(t)) continue;
            ItemStack curStack = inv.getStack(t);
            int cur = tier(curStack, t);
            boolean hotbarLike = t < 9 || t == OFFHAND;
            int tid = slotIdOf(h, inv, t);
            if (!hotbarLike && tid < 0) continue;
            for (Slot s : h.slots) {
                if (!s.hasStack()) continue;
                boolean own = s.inventory == inv;
                int idx = own ? s.getIndex() : -1;
                if (own && (targets.contains(idx) || idx >= 36)) continue; // не воруем из других ценных слотов и брони
                ItemStack ss = s.getStack();
                int tr = tier(ss, t);
                if (tr <= 0) continue;
                if (isUnique(t)) { // в соседних «уникальных» слотах (стрелы) такие же не нужны — разные виды
                    boolean dup = false;
                    for (int t2 : targets) {
                        if (t2 == t || !isUnique(t2)) continue;
                        ItemStack o = inv.getStack(t2);
                        if (!o.isEmpty() && ItemStack.areItemsAndComponentsEqual(o, ss)) {
                            dup = true;
                            break;
                        }
                    }
                    if (dup) continue;
                }
                int gain = tr - cur;
                boolean topUp = false;
                if (gain <= 0) { // то же самое, но стопка не полная — докладываем
                    if (tid < 0 || curStack.isEmpty() || curStack.getCount() >= curStack.getMaxCount()
                            || !ItemStack.areItemsAndComponentsEqual(curStack, ss)) continue;
                    gain = 1;
                    topUp = true;
                }
                if (gain > bestGain) {
                    bestGain = gain;
                    jobSource = s.id;
                    jobTarget = t;
                    jobTier = tr;
                    jobTargetSlotId = tid;
                    jobCurTier = cur;
                    jobCurCount = curStack.getCount();
                    jobTopUp = topUp;
                    jobSilent = topUp || !hotbarLike;
                }
            }
        }
        return bestGain > 0;
    }

    // ---------- Броня ----------

    private static final String[] ARMOR_SUFFIX = {"_helmet", "_chestplate", "_leggings", "_boots"};

    /** Оценка алмазной/незеритовой брони: уровень защиты, потом материал. −1 — не подходит. */
    private static int armorScore(ItemStack st, String suffix) {
        if (st.isEmpty()) return -1;
        String p = pathOf(st);
        if (!p.endsWith(suffix)) return -1;
        int mat = p.startsWith("netherite_") ? 5 : p.startsWith("diamond_") ? 0 : -1;
        if (mat < 0) return -1;
        Map<String, Integer> e = enchMap(enchOf(st));
        int epf = lvl(e, "minecraft:protection") + 2 * (lvl(e, "minecraft:fire_protection")
                + lvl(e, "minecraft:blast_protection") + lvl(e, "minecraft:projectile_protection"));
        return epf * 10 + mat;
    }

    /** Окно инвентаря: лучшие алмазные/незеритовые вещи из инвентаря надеваются сами. */
    private static void planArmor(ClientPlayerEntity pl, ScreenHandler h) {
        PlayerInventory inv = pl.getInventory();
        if (h.slots.size() < 9) return;
        for (int part = 0; part < 4; part++) {
            Slot armor = h.slots.get(5 + part); // 5 шлем, 6 нагрудник, 7 поножи, 8 ботинки
            if (armor.inventory != inv) continue;
            String suf = ARMOR_SUFFIX[part];
            ItemStack worn = armor.getStack();
            if (!worn.isEmpty() && !pathOf(worn).endsWith(suf)) continue; // элитры, тыква и т. п. не трогаем
            if (enchOf(worn).contains("minecraft:binding_curse=1")) continue;
            int wornScore = armorScore(worn, suf);
            int best = wornScore, src = -1;
            for (Slot s : h.slots) {
                if (s.inventory != inv || s.getIndex() >= 36 || !s.hasStack()) continue;
                int sc = armorScore(s.getStack(), suf);
                if (sc > best) {
                    best = sc;
                    src = s.id;
                }
            }
            if (src < 0) continue;
            armorQ.add(new int[]{src, 1});
            armorQ.add(new int[]{armor.id, 0});
            if (!worn.isEmpty()) armorQ.add(new int[]{src, 0}); // снятое кладём на место надетого
        }
    }

    /**
     * Алмазная/незеритовая броня в инвентаре, которая хуже лучшей (надетой или лежащей): в окне сундука/шалкера
     * кладётся в свободную клетку, в окне инвентаря выбрасывается. Лучшая остаётся.
     */
    private static void planJunk(ClientPlayerEntity pl, ScreenHandler h, boolean container) {
        PlayerInventory inv = pl.getInventory();
        boolean storage = h instanceof GenericContainerScreenHandler || h instanceof ShulkerBoxScreenHandler;
        if (container && !storage) return;
        List<Integer> free = new ArrayList<>();
        if (container) {
            for (Slot s : h.slots) if (s.inventory != inv && !s.hasStack()) free.add(s.id);
        }
        Set<Integer> reserved = targetSlots(); // назначенные клетки (там лежит лучшая броня) не трогаем
        EquipmentSlot[] eq = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int part = 0; part < 4; part++) {
            String suf = ARMOR_SUFFIX[part];
            int wornScore = armorScore(pl.getEquippedStack(eq[part]), suf);
            int best = wornScore, keep = -1;
            List<Slot> mine = new ArrayList<>();
            for (Slot s : h.slots) {
                if (s.inventory != inv || s.getIndex() >= 36 || !s.hasStack()) continue;
                int sc = armorScore(s.getStack(), suf);
                if (sc < 0) continue;
                if (!reserved.contains(s.getIndex())) mine.add(s);
                if (sc > best) {
                    best = sc;
                    keep = s.id;
                }
            }
            for (Slot s : mine) {
                if (s.id == keep) continue;
                if (container) {
                    if (free.isEmpty()) continue; // сундук полон — оставляем
                    junkQ.add(new int[]{s.id, free.remove(0)});
                } else {
                    junkQ.add(new int[]{s.id, -1});
                }
            }
        }
        junkStep = 0;
    }

    private static void junkTick(MinecraftClient mc, ScreenHandler h) {
        ClientPlayerEntity p = mc.player;
        int[] j = junkQ.get(0);
        jobSilent = false;
        switch (junkStep) {
            case 0 -> {
                if (!h.getCursorStack().isEmpty()) { // в руке что-то есть — не рискуем
                    junkQ.clear();
                    junkStep = 0;
                    return;
                }
                if (!junkMoved) {
                    double[] cx = new double[1], cy = new double[1];
                    GLFW.glfwGetCursorPos(mc.getWindow().getHandle(), cx, cy);
                    savedX = cx[0];
                    savedY = cy[0];
                    junkMoved = true;
                }
                moveCursor(mc, h, j[0]);
            }
            case 1 -> {
                if (j[1] < 0) {
                    mc.interactionManager.clickSlot(h.syncId, j[0], 1, SlotActionType.THROW, p);
                    junkStep = 4; // дальше ничего не нужно
                } else {
                    mc.interactionManager.clickSlot(h.syncId, j[0], 0, SlotActionType.PICKUP, p);
                }
            }
            case 2 -> moveCursor(mc, h, j[1]);
            case 3 -> mc.interactionManager.clickSlot(h.syncId, j[1], 0, SlotActionType.PICKUP, p);
            case 4 -> {
                if (!h.getCursorStack().isEmpty()) mc.interactionManager.clickSlot(h.syncId, j[0], 0, SlotActionType.PICKUP, p);
            }
            default -> {
                junkQ.remove(0);
                junkStep = 0;
                if (junkQ.isEmpty() && junkMoved) {
                    GLFW.glfwSetCursorPos(mc.getWindow().getHandle(), savedX, savedY);
                    junkMoved = false;
                }
                cooldown = Math.max(1, ClickerConfig.valueDelay);
                return;
            }
        }
        junkStep++;
        cooldown = 2; // чтобы было видно, как курсор едет
    }

    // ---------- Перекладка курсором ----------

    private static void moveCursor(MinecraftClient mc, ScreenHandler h, int slotId) {
        if (jobSilent || slotId < 0 || slotId >= h.slots.size()) return;
        Slot s = h.slots.get(slotId);
        var w = mc.getWindow();
        double k = w.getWidth() / (double) Math.max(1, w.getScaledWidth());
        GLFW.glfwSetCursorPos(w.getHandle(), (screenX + s.x + 8) * k, (screenY + s.y + 8) * k);
    }

    private static void restoreCursor(MinecraftClient mc) {
        if (!jobSilent) GLFW.glfwSetCursorPos(mc.getWindow().getHandle(), savedX, savedY);
        cursorStep = -1;
    }

    /** Куда кладём вытесненный предмет: свободная клетка инвентаря, иначе — откуда взяли. */
    private static int cursorDest(ScreenHandler h) {
        if (jobFreeSlotId >= 0 && jobFreeSlotId < h.slots.size() && !h.slots.get(jobFreeSlotId).hasStack()) return jobFreeSlotId;
        return jobSource;
    }

    private static void cursorTick(MinecraftClient mc, ScreenHandler h) {
        ClientPlayerEntity p = mc.player;
        switch (cursorStep) {
            case 0 -> {
                double[] cx = new double[1], cy = new double[1];
                GLFW.glfwGetCursorPos(mc.getWindow().getHandle(), cx, cy);
                savedX = cx[0];
                savedY = cy[0];
                if (!h.getCursorStack().isEmpty()) { // в руке уже что-то есть — не рискуем
                    givenUp.add(jobTarget);
                    jobSource = -1;
                    cursorStep = -1;
                    return;
                }
                moveCursor(mc, h, jobSource);
            }
            case 1 -> mc.interactionManager.clickSlot(h.syncId, jobSource, 0, SlotActionType.PICKUP, p);
            case 2 -> moveCursor(mc, h, jobTargetSlotId);
            case 3 -> mc.interactionManager.clickSlot(h.syncId, jobTargetSlotId, 0, SlotActionType.PICKUP, p);
            case 4 -> moveCursor(mc, h, jobTopUp ? jobSource : cursorDest(h));
            case 5 -> {
                if (!h.getCursorStack().isEmpty()) {
                    mc.interactionManager.clickSlot(h.syncId, jobTopUp ? jobSource : cursorDest(h), 0, SlotActionType.PICKUP, p);
                }
            }
            default -> {
                restoreCursor(mc);
                ItemStack now = p.getInventory().getStack(jobTarget);
                int nt = tier(now, jobTarget);
                boolean ok = nt > jobCurTier || (nt > 0 && now.getCount() > jobCurCount);
                if (!ok) givenUp.add(jobTarget);
                jobSource = -1;
                cooldown = Math.max(0, ClickerConfig.valueDelay);
                return;
            }
        }
        cursorStep++;
        cooldown = jobSilent ? Math.max(1, ClickerConfig.valueDelay) : 2; // чтобы было видно, как курсор едет
    }

    // ---------- Значки на слотах ----------

    /** Цветной уголок и номер уровня на ценных предметах; рамка на назначенных слотах. */
    public static void drawMarks(DrawContext ctx, ScreenHandler h, int x, int y) {
        screenX = x;
        screenY = y;
        if (!ClickerConfig.valueOn || !ClickerConfig.valueMarks || rules.isEmpty()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return;
        PlayerInventory inv = mc.player.getInventory();
        Set<Integer> targets = new LinkedHashSet<>();
        for (Rule r : rules) if (r.enabled) targets.add(r.slot);
        var tr = mc.textRenderer;
        for (Slot s : h.slots) {
            int sx = x + s.x, sy = y + s.y;
            if (s.inventory == inv && targets.contains(s.getIndex())) {
                // назначенный слот — тонкая золотая рамка
                int c = 0x88F2C94C;
                ctx.fill(sx - 1, sy - 1, sx + 17, sy, c);
                ctx.fill(sx - 1, sy + 16, sx + 17, sy + 17, c);
                ctx.fill(sx - 1, sy, sx, sy + 16, c);
                ctx.fill(sx + 16, sy, sx + 17, sy + 16, c);
            }
            if (!s.hasStack()) continue;
            Rule r = best(s.getStack());
            if (r == null) continue;
            int et = effTier(r, s.getStack());
            int col = TIER_COLORS[et];
            ctx.fill(sx, sy, sx + 6, sy + 7, 0xCC000000);
            ctx.drawText(tr, Text.literal(String.valueOf(et)), sx + 1, sy, col, false);
        }
        if (!marking.isEmpty()) {
            String t = I18n.t("Отметка: нажмите 1–9 или F, Esc — отмена");
            int w = tr.getWidth(t) + 26;
            int cx = ctx.getScaledWindowWidth() / 2 - w / 2;
            int ty = Math.max(2, y - 26);
            ctx.fill(cx - 1, ty - 1, cx + w + 1, ty + 19, 0xFFF2C94C);
            ctx.fill(cx, ty, cx + w, ty + 18, 0xF0161B21);
            ctx.drawItem(marking, cx + 2, ty + 1);
            ctx.drawTextWithShadow(tr, Text.literal(t), cx + 22, ty + 5, 0xFFFFFFFF);
        }
    }

    /** Подпись для подсказки в меню. */
    public static Text tierText(int tier) {
        return Text.literal("★" + tier + " " + I18n.t(TIER_NAMES[tier])).formatted(Formatting.BOLD);
    }
}
