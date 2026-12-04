package com.smoothmotionblur.gui;

import com.smoothmotionblur.config.MotionBlurConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

/**
 * Settings screen: two toggle switches, a strength slider, a recording preset and a Done button.
 * The world keeps running behind it so changes can be previewed live.
 */
public final class MotionBlurScreen extends Screen {
    private static final int PANEL_WIDTH = 260;
    private static final int PANEL_HEIGHT = 196;
    private static final int ROW_HEIGHT = 20;

    private static final int COLOR_PANEL = 0xE6141922;
    private static final int COLOR_PANEL_BORDER = 0xFF2A3342;
    private static final int COLOR_ACCENT = 0xFF4CC9F0;
    private static final int COLOR_ROW = 0xFF1E2531;
    private static final int COLOR_ROW_HOVER = 0xFF283142;
    private static final int COLOR_SWITCH_OFF = 0xFF5A6272;
    private static final int COLOR_SWITCH_ON = 0xFF3DDC97;
    private static final int COLOR_KNOB = 0xFFF5F7FA;
    private static final int COLOR_TEXT = 0xFFE8ECF2;
    private static final int COLOR_TEXT_DIM = 0xFF8A93A3;

    private final Screen parent;
    private final MotionBlurConfig config = MotionBlurConfig.get();

    private ButtonWidget motionToggle;
    private ButtonWidget hudToggle;
    private StrengthSlider slider;

    private float motionAnim = config.enabled ? 1f : 0f;
    private float hudAnim = config.hudBlur ? 1f : 0f;

    private int panelLeft;
    private int panelTop;

    public MotionBlurScreen(Screen parent) {
        super(Text.translatable("screen.smoothmotionblur.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelLeft = (this.width - PANEL_WIDTH) / 2;
        panelTop = (this.height - PANEL_HEIGHT) / 2;

        int x = panelLeft + 16;
        int w = PANEL_WIDTH - 32;
        int y = panelTop + 34;

        // Toggle rows are plain buttons; the switch graphics are drawn over them in render().
        motionToggle = this.addDrawableChild(ButtonWidget.builder(Text.empty(), button -> {
            config.enabled = !config.enabled;
            MotionBlurConfig.save();
        }).dimensions(x, y, w, ROW_HEIGHT).build());
        y += ROW_HEIGHT + 6;

        slider = this.addDrawableChild(new StrengthSlider(x, y, w, ROW_HEIGHT, config));
        y += ROW_HEIGHT + 6;

        hudToggle = this.addDrawableChild(ButtonWidget.builder(Text.empty(), button -> {
            config.hudBlur = !config.hudBlur;
            MotionBlurConfig.save();
        }).dimensions(x, y, w, ROW_HEIGHT).build());
        y += ROW_HEIGHT + 10;

        this.addDrawableChild(ButtonWidget.builder(Text.translatable("gui.smoothmotionblur.recording"), button -> {
            config.applyRecordingPreset();
            MotionBlurConfig.save();
            slider.syncFromConfig();
        }).dimensions(x, y, w, ROW_HEIGHT).build());
        y += ROW_HEIGHT + 6;

        this.addDrawableChild(ButtonWidget.builder(Text.translatable("gui.done"), button -> this.close())
                .dimensions(x, y, w, ROW_HEIGHT).build());
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        super.renderBackground(context, mouseX, mouseY, deltaTicks);

        int right = panelLeft + PANEL_WIDTH;
        int bottom = panelTop + PANEL_HEIGHT;

        // Panel with a 1px border, trimmed corners and a cyan accent line on top.
        context.fill(panelLeft - 1, panelTop + 1, right + 1, bottom - 1, COLOR_PANEL_BORDER);
        context.fill(panelLeft + 1, panelTop - 1, right - 1, bottom + 1, COLOR_PANEL_BORDER);
        context.fill(panelLeft, panelTop, right, bottom, COLOR_PANEL);
        context.fill(panelLeft + 1, panelTop, right - 1, panelTop + 2, COLOR_ACCENT);

        context.drawTextWithShadow(this.textRenderer, this.title, panelLeft + 16, panelTop + 14, COLOR_TEXT);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float deltaTicks) {
        motionAnim = approach(motionAnim, config.enabled ? 1f : 0f);
        hudAnim = approach(hudAnim, config.hudBlur ? 1f : 0f);

        super.render(context, mouseX, mouseY, deltaTicks);

        drawSwitchRow(context, motionToggle, Text.translatable("gui.smoothmotionblur.motion_blur"), motionAnim);
        drawSwitchRow(context, hudToggle, Text.translatable("gui.smoothmotionblur.hud_blur"), hudAnim);

        Text footer = Text.translatable("gui.smoothmotionblur.footer");
        int footerX = panelLeft + (PANEL_WIDTH - this.textRenderer.getWidth(footer)) / 2;
        context.drawTextWithShadow(this.textRenderer, footer, footerX, panelTop + PANEL_HEIGHT - 12, COLOR_TEXT_DIM);
    }

    private void drawSwitchRow(DrawContext context, ClickableWidget row, Text label, float anim) {
        int x = row.getX();
        int y = row.getY();
        int w = row.getWidth();
        int h = row.getHeight();

        // Cover the vanilla button face with a flat row.
        context.fill(x, y, x + w, y + h, COLOR_PANEL_BORDER);
        context.fill(x + 1, y + 1, x + w - 1, y + h - 1, row.isHovered() ? COLOR_ROW_HOVER : COLOR_ROW);

        int textY = y + (h - this.textRenderer.fontHeight) / 2 + 1;
        context.drawTextWithShadow(this.textRenderer, label, x + 8, textY, COLOR_TEXT);

        // Switch: 30x12 pill with trimmed corners and a sliding square knob.
        int switchW = 30;
        int switchH = 12;
        int switchX = x + w - switchW - 8;
        int switchY = y + (h - switchH) / 2;
        int trackColor = lerpColor(COLOR_SWITCH_OFF, COLOR_SWITCH_ON, anim);
        context.fill(switchX + 1, switchY, switchX + switchW - 1, switchY + switchH, trackColor);
        context.fill(switchX, switchY + 1, switchX + switchW, switchY + switchH - 1, trackColor);

        int knobSize = switchH - 4;
        int knobX = switchX + 2 + Math.round((switchW - knobSize - 4) * anim);
        int knobY = switchY + 2;
        context.fill(knobX, knobY, knobX + knobSize, knobY + knobSize, COLOR_KNOB);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        MotionBlurConfig.save();
    }

    @Override
    public void close() {
        if (this.client != null) {
            this.client.setScreen(parent);
        }
    }

    private static float approach(float current, float target) {
        float next = current + (target - current) * 0.35f;
        return Math.abs(target - next) < 0.01f ? target : next;
    }

    private static int lerpColor(int from, int to, float t) {
        int r = (int) (((from >> 16) & 0xFF) + ((((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t));
        int g = (int) (((from >> 8) & 0xFF) + ((((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t));
        int b = (int) ((from & 0xFF) + (((to & 0xFF) - (from & 0xFF)) * t));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Vanilla slider wired to the config; 0-100 in whole percent. */
    private static final class StrengthSlider extends SliderWidget {
        private final MotionBlurConfig config;

        StrengthSlider(int x, int y, int width, int height, MotionBlurConfig config) {
            super(x, y, width, height, Text.empty(), config.strength / 100.0);
            this.config = config;
            updateMessage();
        }

        void syncFromConfig() {
            this.value = config.strength / 100.0;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            int percent = (int) Math.round(this.value * 100.0);
            setMessage(Text.translatable("gui.smoothmotionblur.strength", percent));
        }

        @Override
        protected void applyValue() {
            config.setStrength((int) Math.round(this.value * 100.0));
        }
    }
}
