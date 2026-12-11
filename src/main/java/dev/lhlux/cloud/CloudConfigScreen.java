package dev.lhlux.cloud;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

public final class CloudConfigScreen extends Screen {
    private final Screen parent;

    public CloudConfigScreen(Screen parent) {
        super(tr("title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        var config = CloudSettings.get();
        int span = Math.min(318, width - 20);
        int half = (span - 6) / 2, x = (width - span) / 2, r = x + half + 6;
        int y = 41;

        cycle(x,y,half, "enabled", config.enabled ? "yes" : "no", () -> config.enabled = !config.enabled);
        cycle(r,y,half, "style", name(config.style), () ->
                config.style = CloudShape.Style.values()[(config.style.ordinal() + 1) % CloudShape.Style.values().length]);
        y += 22;
        cycle(x,y,half, "quality", name(config.quality), () ->
                config.quality = CloudShape.Quality.values()[(config.quality.ordinal() + 1) % CloudShape.Quality.values().length]);
        slider(r,y,half,"layers",1,3,config.layers, v -> config.layers = Math.round(v), v -> Integer.toString(Math.round(v)));
        y += 22;
        slider(x,y,half,"coverage",.1f,.9f,config.coverage, v -> config.coverage = Math.round(v * 100) / 100f, CloudConfigScreen::percent);
        slider(r,y,half,"wind",0,3,config.windSpeed, v -> config.windSpeed = Math.round(v * 100) / 100f, CloudConfigScreen::percent);
        y += 22;
        slider(x,y,half,"altitude",-48,96,config.altitudeOffset, v -> config.altitudeOffset = Math.round(v), CloudConfigScreen::blocks);
        slider(r,y,half,"separation",24,96,config.layerSeparation, v -> config.layerSeparation = Math.round(v), CloudConfigScreen::blocks);

        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(width / 2 - 52, height - 27, 104, 20).build());
    }

    private void cycle(int x, int y, int w, String key, String value, Runnable action) {
        addRenderableWidget(Button.builder(tr(key, tr("value." + value)), button -> {
            action.run();
            rebuildWidgets();
        }).bounds(x,y,w,20).build());
    }

    private void slider(int x, int y, int w, String key, float min, float max, float current,
                        Consumer<Float> setter, Function<Float, String> label) {
        addRenderableWidget(new AbstractSliderButton(x,y,w,20,tr(key,label.apply(current)),(current-min)/(max-min)) {
            private float amount() { return min + (float)value * (max - min); }
            @Override protected void updateMessage() { setMessage(tr(key,label.apply(amount()))); }
            @Override protected void applyValue() { setter.accept(amount()); }
        });
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partial) {
        renderBackground(gfx);
        gfx.drawCenteredString(font,title,width / 2,13,0xFFFFFF);
        if (minecraft != null) {
            var display = tr("status." + name(CloudRenderer.status(minecraft)));
            int y = 133;
            for (var line : font.split(display, width - 24)) {
                if (y + 9 > height - 29) break;
                gfx.drawCenteredString(font, line, width / 2, y, 0xBDDAEC);
                y += 10;
            }
        }
        super.render(gfx,mouseX,mouseY,partial);
    }

    @Override
    public void onClose() {
        CloudSettings.get().save();
        if (minecraft != null) minecraft.setScreen(parent);
    }

    private static String name(Enum<?> value) { return value.name().toLowerCase(Locale.ROOT); }
    private static String percent(float value) { return Math.round(value * 100) + "%"; }
    private static String blocks(float value) { return Math.round(value) + " m"; }
    private static Component tr(String key, Object... args) { return Component.translatable("screen.livinghorizons_lux.clouds." + key,args); }
}
