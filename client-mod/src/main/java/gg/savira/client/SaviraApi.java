package gg.savira.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * The Savira server, with the session the launcher writes to config/savira-session.json when it
 * starts the game (only the Savira token; deleted again when the game closes). Answers come back
 * on the client thread.
 */
public final class SaviraApi {
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("savira-session.json");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build();
    private static String api, token;
    private static boolean read;

    private SaviraApi() {}

    private static synchronized boolean session() {
        if (!read) {
            read = true;
            try {
                JsonObject s = JsonParser.parseString(Files.readString(FILE)).getAsJsonObject();
                String a = s.get("api").getAsString(), t = s.get("token").getAsString();
                if (a.startsWith("https://") && !t.isBlank()) { api = a.replaceAll("/+$", ""); token = t; }
            } catch (Exception ignored) { /* Started without the launcher. */ }
        }
        return token != null;
    }

    public static boolean available() { return session(); }

    /** GET or POST (body != null) to the API; onDone gets the JSON, onError a German message. */
    public static void call(String method, String path, JsonObject body, Consumer<JsonObject> onDone, Consumer<String> onError) {
        if (!session()) { onError.accept("Starte Minecraft über den Savira-Launcher, um den Shop zu nutzen."); return; }
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(api + path)).timeout(Duration.ofSeconds(15))
            .header("Authorization", "Bearer " + token).header("User-Agent", "Savira-Mod");
        if (body != null) req.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        else req.method(method, HttpRequest.BodyPublishers.noBody());
        CompletableFuture<HttpResponse<String>> f = HTTP.sendAsync(req.build(), HttpResponse.BodyHandlers.ofString());
        f.whenComplete((res, err) -> MinecraftClient.getInstance().execute(() -> {
            if (err != null) { onError.accept("Savira-Server nicht erreichbar."); return; }
            JsonObject json;
            try { JsonElement e = JsonParser.parseString(res.body()); json = e.isJsonObject() ? e.getAsJsonObject() : new JsonObject(); }
            catch (Exception e) { json = new JsonObject(); }
            if (res.statusCode() >= 200 && res.statusCode() < 300) onDone.accept(json);
            else if (res.statusCode() == 401) onError.accept("Sitzung abgelaufen. Starte das Spiel neu über den Launcher.");
            else onError.accept(json.has("error") ? json.get("error").getAsString() : "Fehler " + res.statusCode());
        }));
    }
}
