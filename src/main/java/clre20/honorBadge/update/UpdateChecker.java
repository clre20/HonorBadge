package clre20.honorBadge.update;

import clre20.honorBadge.HonorBadge;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * 向 GitHub Releases 檢查更新。
 * <ul>
 *   <li>全部非同步，使用插件共用的單一網路執行緒，不另開執行緒。</li>
 *   <li>結果快取 10 分鐘（失敗只快取 1 分鐘），同時多個請求會共用同一次查詢。</li>
 *   <li>沒有定時輪詢，只在啟動、/hb version、管理員登入時查詢。</li>
 * </ul>
 */
public final class UpdateChecker {

    public static final String REPO = "clre20/HonorBadge";
    public static final String RELEASES_URL = "https://github.com/" + REPO + "/releases";
    private static final long CACHE_MILLIS = 10 * 60 * 1000L;
    private static final long FAIL_CACHE_MILLIS = 60 * 1000L;

    public enum Status { LATEST, OUTDATED, DEV_NEWER, NO_RELEASE, FAILED }

    public record Result(Status status, String current, String latest, String url, String error) {
    }

    private final HonorBadge plugin;
    private final ExecutorService netExecutor;
    private final String current;

    private Result cached;
    private long cachedAt;
    private CompletableFuture<Result> inFlight;

    public UpdateChecker(HonorBadge plugin, ExecutorService netExecutor) {
        this.plugin = plugin;
        this.current = plugin.getPluginMeta().getVersion();
        this.netExecutor = netExecutor;
    }

    public String currentVersion() {
        return current;
    }

    public synchronized CompletableFuture<Result> check() {
        long now = System.currentTimeMillis();
        if (cached != null) {
            long ttl = cached.status() == Status.FAILED ? FAIL_CACHE_MILLIS : CACHE_MILLIS;
            if (now - cachedAt < ttl) {
                return CompletableFuture.completedFuture(cached);
            }
        }
        if (inFlight != null) {
            return inFlight;
        }
        // 讀 github.com 的轉址取得最新版本（不走 API，不受每小時 60 次限制）
        CompletableFuture<Result> future = UpdateLookup.latest(REPO, "HonorBadge/" + current)
                .thenApply(this::toResult)
                .exceptionally(e -> new Result(Status.FAILED, current, null, RELEASES_URL,
                        e.getCause() != null ? e.getCause().toString() : e.toString()));
        inFlight = future;
        future.whenComplete((result, error) -> {
            synchronized (UpdateChecker.this) {
                cached = result;
                cachedAt = System.currentTimeMillis();
                inFlight = null;
            }
        });
        return future;
    }

    private Result toResult(String latest) {
        if (latest == null || latest.isBlank()) {
            return new Result(Status.NO_RELEASE, current, null, RELEASES_URL, null);
        }
        int cmp = compare(stripV(current), latest);
        Status status = cmp < 0 ? Status.OUTDATED : cmp > 0 ? Status.DEV_NEWER : Status.LATEST;
        return new Result(status, current, latest, RELEASES_URL + "/tag/v" + latest, null);
    }

    static String stripV(String version) {
        String v = version.trim();
        return v.startsWith("v") || v.startsWith("V") ? v.substring(1) : v;
    }

    /** 依數字逐段比較，例如 1.10.0 > 1.9.3；非數字部分（如 -SNAPSHOT）忽略。 */
    static int compare(String a, String b) {
        String[] pa = a.split("[.\\-+]");
        String[] pb = b.split("[.\\-+]");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int x = i < pa.length ? number(pa[i]) : 0;
            int y = i < pb.length ? number(pb[i]) : 0;
            if (x != y) {
                return Integer.compare(x, y);
            }
        }
        return 0;
    }

    private static int number(String part) {
        StringBuilder digits = new StringBuilder();
        for (char c : part.toCharArray()) {
            if (Character.isDigit(c)) {
                digits.append(c);
            } else {
                break;
            }
        }
        if (digits.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }
}
