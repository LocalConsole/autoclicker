package com.example.universalmod;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** Выбор зачарований правила: какие важны и какого уровня. Остальные зачарования предмета не мешают. */
public class ValueEnchantScreen extends Screen {
    private static final int ROW_H = 22;
    private static final int ACCENT = 0xFFF2C94C;

    private final Screen parent;
    private final ValueSystem.Rule rule;
    private int first = 0;
    private int px, py, pw, ph, listY, listRows;

    public ValueEnchantScreen(Screen parent, ValueSystem.Rule rule) {
        super(Text.literal(I18n.t("Зачарования правила")));
        this.parent = parent;
        this.rule = rule;
    }

    private void touch() {
        // включили зачарования, а режим был «не важны» — включаем «не ниже»
        ValueSystem.save();
        clearAndInit();
    }

    @Override
    protected void init() {
        pw = Math.min(420, this.width - 16);
        ph = Math.min(this.height - 16, 70 + Math.max(3, rule.ench.size()) * ROW_H + 50);
        px = (this.width - pw) / 2;
        py = (this.height - ph) / 2;
        listY = py + 44;
        listRows = Math.max(1, (py + ph - 54 - listY) / ROW_H);
        first = Math.max(0, Math.min(first, Math.max(0, rule.ench.size() - listRows)));

        int right = px + pw - 10;
        for (int i = 0; i < listRows; i++) {
            int idx = first + i;
            if (idx >= rule.ench.size()) break;
            final int fi = idx;
            String e = rule.ench.get(idx);
            String id = ValueSystem.enchId(e);
            boolean off = rule.enchOff.contains(id);
            int y = listY + i * ROW_H + 2;
            addDrawableChild(ButtonWidget.builder(Text.literal(off ? I18n.t("ВЫКЛ") : I18n.t("ВКЛ")), b -> {
                if (rule.enchOff.contains(id)) rule.enchOff.remove(id);
                else rule.enchOff.add(id);
                if (rule.enchMode == 0) rule.enchMode = 1;
                touch();
            }).dimensions(right - 50, y, 50, 18).tooltip(Tooltip.of(Text.literal(I18n.t("Учитывать это зачарование или нет")))).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("+"), b -> {
                rule.ench.set(fi, id + "=" + Math.min(255, ValueSystem.enchLevel(rule.ench.get(fi)) + 1));
                touch();
            }).dimensions(right - 50 - 4 - 16, y, 16, 18).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("−"), b -> {
                rule.ench.set(fi, id + "=" + Math.max(1, ValueSystem.enchLevel(rule.ench.get(fi)) - 1));
                touch();
            }).dimensions(right - 50 - 4 - 16 - 36, y, 16, 18).build());
        }

        int by = py + ph - 48;
        String mode = switch (rule.enchMode) {
            case 1 -> I18n.t("Уровень: точно");
            case 2 -> I18n.t("Уровень: не ниже");
            default -> I18n.t("Зачарования: не важны");
        };
        addDrawableChild(ButtonWidget.builder(Text.literal(mode), b -> {
            rule.enchMode = (rule.enchMode + 1) % 3;
            touch();
        }).dimensions(px + 8, by, 150, 20).tooltip(Tooltip.of(Text.literal(
                I18n.t("Точно — уровень должен совпасть (острота 5 — только острота 5). Не ниже — подойдёт и выше. Не важны — зачарования не смотрим")))).build());
        addDrawableChild(ButtonWidget.builder(Text.literal(I18n.t("Взять из руки")), b -> {
            if (this.client == null || this.client.player == null) return;
            ItemStack hand = this.client.player.getMainHandStack();
            if (hand.isEmpty() || !ValueSystem.itemId(hand).equals(rule.item)) return;
            List<String> en = ValueSystem.enchOf(hand);
            if (en.isEmpty()) return;
            rule.ench = new ArrayList<>(en);
            rule.enchOff = new ArrayList<>();
            if (rule.enchMode == 0) rule.enchMode = 1;
            touch();
        }).dimensions(px + 162, by, 120, 20).tooltip(Tooltip.of(Text.literal(I18n.t("Записать зачарования с такого же предмета в основной руке")))).build());
        addDrawableChild(ButtonWidget.builder(Text.literal(I18n.t("Готово")), b -> close())
                .dimensions(px + pw - 128, by + 24, 120, 20).build());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int max = Math.max(0, rule.ench.size() - listRows);
        int nf = Math.max(0, Math.min(max, first - (int) Math.signum(verticalAmount)));
        if (nf != first) {
            first = nf;
            clearAndInit();
        }
        return true;
    }

    @Override
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.renderBackground(ctx, mouseX, mouseY, delta);
        ctx.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, 0xFF2E3742);
        ctx.fill(px, py, px + pw, py + ph, 0xF0161B21);
        ctx.fill(px, py, px + pw, py + 22, 0xFF1E2630);
        ctx.fill(px, py + 22, px + pw, py + 23, ACCENT);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        var tr = this.textRenderer;
        ctx.drawTextWithShadow(tr, this.title, px + 8, py + 7, 0xFFFFFFFF);
        String lab = tr.trimToWidth(ValueSystem.label(rule), pw - 16);
        ctx.drawTextWithShadow(tr, Text.literal(lab), px + 8, py + 28, 0xFFB8C0C8);
        if (rule.ench.isEmpty()) {
            ctx.drawCenteredTextWithShadow(tr, Text.literal(I18n.t("Зачарований нет. Возьмите в руку такой же предмет с зачарованиями")), this.width / 2, listY + 10, 0xFF9AA4AE);
            ctx.drawCenteredTextWithShadow(tr, Text.literal(I18n.t("и нажмите «Взять из руки»")), this.width / 2, listY + 22, 0xFF9AA4AE);
            return;
        }
        for (int i = 0; i < listRows; i++) {
            int idx = first + i;
            if (idx >= rule.ench.size()) break;
            String e = rule.ench.get(idx);
            boolean off = rule.enchOff.contains(ValueSystem.enchId(e));
            int y = listY + i * ROW_H;
            int right = px + pw - 10;
            String name = ValueSystem.enchText(List.of(ValueSystem.enchId(e) + "=1"));
            // убираем «I» в конце: уровень рисуем отдельно
            int sp = name.lastIndexOf(' ');
            if (sp > 0) name = name.substring(0, sp);
            int col = off || rule.enchMode == 0 ? 0xFF6F7A86 : 0xFFFFFFFF;
            ctx.drawTextWithShadow(tr, Text.literal(tr.trimToWidth(name, right - 50 - 4 - 16 - 36 - px - 20)), px + 12, y + 7, col);
            String lv = String.valueOf(ValueSystem.enchLevel(e));
            ctx.drawCenteredTextWithShadow(tr, Text.literal(lv), right - 50 - 4 - 16 - 18, y + 7, col);
        }
    }

    @Override
    public void close() {
        ValueSystem.save();
        if (this.client != null) this.client.setScreen(parent);
    }
}
