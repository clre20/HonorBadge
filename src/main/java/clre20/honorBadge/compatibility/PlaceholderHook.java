package clre20.honorBadge.compatibility;

import clre20.honorBadge.HonorBadge;
import clre20.honorBadge.player.PlayerData;
import clre20.honorBadge.title.Title;
import clre20.honorBadge.util.ColorUtil;
import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * PlaceholderAPI 變數。可能被 TAB 等插件在非主執行緒呼叫，所以只讀取執行緒安全的快取。
 * <ul>
 *   <li>%honorbadge_title%、%honorbadge_title_raw%、%honorbadge_id%、%honorbadge_count%</li>
 *   <li>%honorbadge_display%、%honorbadge_display_&lt;名稱&gt;%</li>
 *   <li>%honorbadge_name_color%、%honorbadge_name_gradient%、%honorbadge_badge%（依稀有度或身分）</li>
 * </ul>
 */
public final class PlaceholderHook extends PlaceholderExpansion {

    private static final int FALLBACK_CACHE_LIMIT = 512;
    private static final java.util.regex.Pattern UNRESOLVED = java.util.regex.Pattern.compile("%[A-Za-z0-9]+_[A-Za-z0-9_:.\\-]+%");

    private final HonorBadge plugin;
    /** 備用文字解析結果快取（解析後字串 → § 格式），上限 512 筆，超過就清空，避免無限增長。 */
    private final Map<String, String> fallbackCache = new ConcurrentHashMap<>();
    /** ID 漸層快取（稀有度|名字 → § 格式）。 */
    private final Map<String, String> gradientCache = new ConcurrentHashMap<>();

    public PlaceholderHook(HonorBadge plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "honorbadge";
    }

    @Override
    public @NotNull String getAuthor() {
        return "Clre20";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    public void clearCache() {
        fallbackCache.clear();
        gradientCache.clear();
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        String key = params.toLowerCase();
        Title title = null;
        PlayerData data = null;
        if (player != null) {
            data = plugin.players().get(player.getUniqueId());
            if (data != null && data.equipped() != null) {
                title = plugin.titles().get(data.equipped());
            }
        }

        switch (key) {
            case "title":
                return title == null ? "" : title.legacyFormatted();
            case "title_raw":
                return title == null ? "" : title.legacyRaw();
            case "id":
                return title == null ? "" : title.id();
            case "id_color":
                return plugin.settings().idColorLegacy();
            case "count":
                return String.valueOf(data == null ? 0 : data.ownedCount());
            case "name_color":
                return nameColor(player, title);
            case "name_gradient":
                return nameGradient(player, title);
            case "badge":
                return badge(player, title);
            default:
                break;
        }

        if (key.equals("display") || key.startsWith("display_")) {
            if (title != null) {
                return title.legacyFormatted();
            }
            String fallbackKey = key.equals("display") ? "default" : key.substring("display_".length());
            String text = fallback(player, plugin.settings().fallback(fallbackKey));
            // 沒戴稱號時，後面接身分的 ID 顏色，讓 TAB 的隊伍顏色（頭頂 ID）跟著身分
            if (plugin.settings().fallbackNameColor() && !text.isEmpty()) {
                text = text + ColorUtil.toLegacyColor(plugin.settings().groupColor(group(player)));
            }
            return text;
        }
        return null;
    }

    /** 玩家的主要身分（預設用 LuckPerms 的 primary group）。 */
    private String group(OfflinePlayer player) {
        if (player == null) {
            return null;
        }
        String ph = plugin.settings().groupPlaceholder();
        if (ph == null || ph.isEmpty()) {
            return null;
        }
        String g = player instanceof Player online ? PlaceholderAPI.setPlaceholders(online, ph) : PlaceholderAPI.setPlaceholders(player, ph);
        return g == null || g.isEmpty() || g.indexOf('%') >= 0 ? null : g.trim();
    }

    private String nameColor(OfflinePlayer player, Title title) {
        if (title != null) {
            return ColorUtil.toLegacyColor(title.idColor());
        }
        return ColorUtil.toLegacyColor(plugin.settings().groupColor(group(player)));
    }

    private String nameGradient(OfflinePlayer player, Title title) {
        String name = player == null || player.getName() == null ? "" : player.getName();
        if (title == null) {
            return ColorUtil.toLegacyColor(plugin.settings().groupColor(group(player))) + name;
        }
        clre20.honorBadge.config.ConfigManager.RarityStyle style = plugin.settings().rarity(title.rarity());
        if (style == null || style.gradient().isEmpty()) {
            return ColorUtil.toLegacyColor(title.idColor()) + name;
        }
        String cacheKey = title.rarity() + "|" + name;
        String cached = gradientCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        String mm = style.gradient().size() == 1
                ? "<" + style.gradient().get(0) + ">" + name
                : "<gradient:" + String.join(":", style.gradient()) + ">" + name + "</gradient>";
        String legacy = ColorUtil.toLegacy(ColorUtil.parse(mm));
        if (gradientCache.size() >= FALLBACK_CACHE_LIMIT) {
            gradientCache.clear();
        }
        gradientCache.put(cacheKey, legacy);
        return legacy;
    }

    /** 徽章字元（材質包的字型圖片），前面加白色讓圖片保持原色，後面空一格。 */
    private String badge(OfflinePlayer player, Title title) {
        String glyph;
        if (title != null && plugin.settings().rarity(title.rarity()) != null) {
            glyph = plugin.settings().rarity(title.rarity()).badge();
        } else {
            glyph = plugin.settings().isStaffGroup(group(player)) ? plugin.settings().badgeStaff() : plugin.settings().badgeNone();
        }
        return glyph == null || glyph.isEmpty() ? "" : "§f" + glyph + "§r ";
    }

    private String fallback(OfflinePlayer player, String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String resolved = text;
        // 避免備用文字又呼叫自己造成無限迴圈
        if (resolved.indexOf('%') >= 0 && !resolved.toLowerCase().contains("%honorbadge_")) {
            resolved = player instanceof Player online
                    ? PlaceholderAPI.setPlaceholders(online, resolved)
                    : PlaceholderAPI.setPlaceholders(player, resolved);
            // 沒裝對應擴充時變數會原樣留下，這裡把它拿掉，避免顯示出 %luckperms_prefix% 這種字
            resolved = UNRESOLVED.matcher(resolved).replaceAll("");
        }
        String cached = fallbackCache.get(resolved);
        if (cached != null) {
            return cached;
        }
        String legacy = ColorUtil.toLegacy(ColorUtil.parse(resolved));
        if (fallbackCache.size() >= FALLBACK_CACHE_LIMIT) {
            fallbackCache.clear();
        }
        fallbackCache.put(resolved, legacy);
        return legacy;
    }
}
