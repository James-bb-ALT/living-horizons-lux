package dev.lhlux.cloud;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.lhlux.LivingHorizonsLuxMod;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class CloudSettings {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static CloudSettings instance;
    boolean enabled;
    CloudShape.Style style = CloudShape.Style.CUMULUS;
    CloudShape.Quality quality = CloudShape.Quality.BALANCED;
    int layers = 2;
    float coverage = .57f;
    int altitudeOffset = 20;
    int layerSeparation = 55;
    float windSpeed = 1f;

    static CloudSettings get() {
        if (instance == null) {
            Path file = file();
            if (Files.isRegularFile(file)) {
                try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    instance = JSON.fromJson(in, CloudSettings.class);
                } catch (IOException | RuntimeException error) {
                    LivingHorizonsLuxMod.LOGGER.warn("Invalid Lux cloud config; retaining stock clouds", error);
                }
            }
            if (instance == null) instance = new CloudSettings();
            instance.sanitize();
        }
        return instance;
    }

    void save() {
        sanitize();
        try (var out = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            JSON.toJson(this, out);
        } catch (IOException | RuntimeException error) {
            LivingHorizonsLuxMod.LOGGER.warn("Could not save Lux cloud settings", error);
        }
    }

    private void sanitize() {
        if (style == null) style = CloudShape.Style.CUMULUS;
        if (quality == null) quality = CloudShape.Quality.BALANCED;
        layers = Math.max(1, Math.min(3, layers));
        altitudeOffset = Math.max(-48, Math.min(96, altitudeOffset));
        layerSeparation = Math.max(24, Math.min(96, layerSeparation));
        coverage = Float.isFinite(coverage) ? Math.max(.1f, Math.min(.9f, coverage)) : .57f;
        windSpeed = Float.isFinite(windSpeed) ? Math.max(0, Math.min(3, windSpeed)) : 1f;
    }

    private static Path file() { return FMLPaths.CONFIGDIR.get().resolve("livinghorizons_lux_clouds.json"); }
}
