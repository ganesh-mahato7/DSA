import java.util.List;
import java.util.Map;

/**
 * Performs computationally intensive financial indicator calculations
 * on a snapshot of historical stock data.
 *
 * CONCURRENCY ROLE: Background worker, submitted to an ExecutorService.
 * ─────────────────────────────────────────────────────────────────────────────
 * This Runnable runs on a thread pool thread, completely separate from
 * the GUI's Event Dispatch Thread (EDT).
 *
 * ALL GUI UPDATES must be dispatched via SwingUtilities.invokeLater() in the
 * callback implementations — never from inside this class directly.
 *
 * DATA SAFETY:
 *   We work exclusively on the snapshot obtained from HistoricalDataStore.
 *   That snapshot is a deep copy, so the live producer can keep adding data
 *   without affecting our calculation or causing race conditions.
 *
 * INDICATORS CALCULATED:
 *   • Simple Moving Average (SMA) — mean of last N prices
 *   • Exponential Moving Average (EMA) — recency-weighted average
 *   • Volatility (Standard Deviation) — spread of prices around mean
 *   • Trend direction — first vs last price comparison
 *   • RSI-style momentum approximation (0–100 scale)
 * ─────────────────────────────────────────────────────────────────────────────
 */
public class IndicatorCalculator implements Runnable {

    // ── Calculation parameters ────────────────────────────────────────────────
    private static final int    SMA_WINDOW       = 10;
    private static final int    EMA_WINDOW       = 10;
    private static final double EMA_SMOOTHING    = 2.0 / (EMA_WINDOW + 1);  // standard EMA multiplier
    private static final long   SIMULATED_DELAY_MS = 1_200;  // per-symbol delay to simulate heavy work

    // ── Dependencies ──────────────────────────────────────────────────────────
    private final HistoricalDataStore dataStore;
    private final CalculationCallback callback;

    // ─────────────────────────────────────────────────────────────────────────
    // Callback interface — all methods called on background thread;
    // implementations MUST use SwingUtilities.invokeLater() to touch GUI.
    // ─────────────────────────────────────────────────────────────────────────

    public interface CalculationCallback {
        /** Called as each symbol completes (percent in 0–100). */
        void onProgress(int percentComplete);

        /** Called once when all indicators are computed. */
        void onComplete(String formattedResults);

        /** Called if the calculation fails or is interrupted. */
        void onError(String errorMessage);
    }

    /**
     * @param dataStore the historical store (we call getSnapshot() to get a safe copy)
     * @param callback  receiver for progress and completion events (GUI thread expected)
     */
    public IndicatorCalculator(HistoricalDataStore dataStore,
                               CalculationCallback callback) {
        this.dataStore = dataStore;
        this.callback  = callback;
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Runnable entry point
    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public void run() {
        try {
            // Take a thread-safe snapshot — no lock held during computation
            Map<String, List<Double>> snapshot = dataStore.getSnapshot();

            if (snapshot.isEmpty()) {
                callback.onComplete("No historical data available.\nStart the data feed and let it run for a few seconds, then try again.");
                return;
            }

            StringBuilder report = new StringBuilder();
            report.append("══════════════════════════════════════════\n");
            report.append("       TECHNICAL INDICATORS REPORT        \n");
            report.append("══════════════════════════════════════════\n\n");

            int totalSymbols = snapshot.size();
            int processed    = 0;

            for (Map.Entry<String, List<Double>> entry : snapshot.entrySet()) {
                if (Thread.currentThread().isInterrupted()) {
                    callback.onError("Calculation cancelled.");
                    return;
                }

                String       symbol = entry.getKey();
                List<Double> prices = entry.getValue();

                // Simulate CPU-intensive work (e.g. large historical datasets)
                Thread.sleep(SIMULATED_DELAY_MS);

                // ── Compute indicators ──────────────────────────────────────
                double sma        = computeSMA(prices, SMA_WINDOW);
                double ema        = computeEMA(prices, EMA_WINDOW);
                double volatility = computeVolatility(prices);
                double trend      = computeTrend(prices);
                double momentum   = computeMomentum(prices);
                double latestPrice = prices.isEmpty() ? 0 : prices.get(prices.size() - 1);

                // ── Format output ───────────────────────────────────────────
                String trendLabel    = trend > 0 ? "▲  Bullish" : "▼  Bearish";
                String momentumLabel = momentum > 60 ? "Overbought ⚠"
                                     : momentum < 40 ? "Oversold ⚠"
                                     : "Neutral";

                report.append(String.format("┌─── %s ────────────────────────────┐\n", symbol));
                report.append(String.format("│  Latest Price   :  $%,.2f%n", latestPrice));
                report.append(String.format("│  SMA(%2d)        :  $%,.2f%n", SMA_WINDOW, sma));
                report.append(String.format("│  EMA(%2d)        :  $%,.2f%n", EMA_WINDOW, ema));
                report.append(String.format("│  Volatility     :   %.4f%n", volatility));
                report.append(String.format("│  Trend          :  %s%n", trendLabel));
                report.append(String.format("│  Momentum (RSI~):  %.1f  [%s]%n", momentum, momentumLabel));
                report.append(String.format("│  Data Points    :  %d quotes%n", prices.size()));
                report.append("└──────────────────────────────────────┘\n\n");

                // Report progress after each symbol
                processed++;
                int percent = (processed * 100) / totalSymbols;
                callback.onProgress(percent);
            }

            report.append("Calculation complete.\n");
            callback.onComplete(report.toString());

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            callback.onError("Calculation interrupted by shutdown.");
        } catch (Exception e) {
            callback.onError("Calculation failed: " + e.getMessage());
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Indicator computation methods (pure functions — no shared state)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Simple Moving Average: arithmetic mean of the last `window` prices.
     *
     * @param prices the full price history (oldest first)
     * @param window number of periods to average
     * @return SMA value, or 0 if no data
     */
    private double computeSMA(List<Double> prices, int window) {
        if (prices.isEmpty()) return 0.0;
        int startIndex = Math.max(0, prices.size() - window);
        double sum = 0.0;
        for (int i = startIndex; i < prices.size(); i++) {
            sum += prices.get(i);
        }
        return sum / (prices.size() - startIndex);
    }

    /**
     * Exponential Moving Average: gives more weight to recent prices.
     * Uses the standard formula: EMA = price × k + prevEMA × (1 − k)
     * where k = 2 / (window + 1).
     *
     * @param prices the full price history
     * @param window number of periods (determines smoothing factor k)
     * @return EMA value, or 0 if no data
     */
    private double computeEMA(List<Double> prices, int window) {
        if (prices.isEmpty()) return 0.0;
        // Seed EMA with the SMA of the first `window` prices
        int seedEnd = Math.min(window, prices.size());
        double ema = 0.0;
        for (int i = 0; i < seedEnd; i++) ema += prices.get(i);
        ema /= seedEnd;

        // Apply EMA formula for the remaining prices
        for (int i = seedEnd; i < prices.size(); i++) {
            ema = prices.get(i) * EMA_SMOOTHING + ema * (1.0 - EMA_SMOOTHING);
        }
        return ema;
    }

    /**
     * Volatility: population standard deviation of all prices.
     * High value = large price swings; low value = stable price.
     *
     * @param prices price history
     * @return standard deviation, or 0 if fewer than 2 data points
     */
    private double computeVolatility(List<Double> prices) {
        if (prices.size() < 2) return 0.0;
        double mean     = prices.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double variance = prices.stream()
                                .mapToDouble(p -> (p - mean) * (p - mean))
                                .average()
                                .orElse(0.0);
        return Math.sqrt(variance);
    }

    /**
     * Trend: net price change from first to last quote (positive = upward).
     *
     * @param prices price history
     * @return price difference (latest − earliest)
     */
    private double computeTrend(List<Double> prices) {
        if (prices.size() < 2) return 0.0;
        return prices.get(prices.size() - 1) - prices.get(0);
    }

    /**
     * Momentum approximation (RSI-style, 0–100 scale).
     * Counts the proportion of up-moves over the last 14 intervals.
     * Values above 60 suggest overbought; below 40 suggest oversold.
     *
     * @param prices price history
     * @return momentum score 0–100
     */
    private double computeMomentum(List<Double> prices) {
        if (prices.size() < 2) return 50.0;
        int lookback = Math.min(14, prices.size() - 1);
        int startIdx = prices.size() - 1 - lookback;
        int gains    = 0;
        for (int i = startIdx; i < prices.size() - 1; i++) {
            if (prices.get(i + 1) > prices.get(i)) gains++;
        }
        return (gains * 100.0) / lookback;
    }
}