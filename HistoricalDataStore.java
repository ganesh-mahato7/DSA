import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe store for historical stock price data.
 *
 * CONCURRENCY DESIGN:
 * ─────────────────────────────────────────────────────────────────────────────
 * Two threads access this store concurrently:
 *   1. DataFeedProducer — calls addQuote() continuously (WRITE)
 *   2. IndicatorCalculator — calls getSnapshot() once per calculation (READ)
 *
 * We use a single intrinsic lock (synchronized on `this`) for simplicity and
 * correctness. The lock is held only briefly during each addQuote() call, so
 * the producer thread is not meaningfully delayed.
 *
 * getSnapshot() returns a DEEP COPY of the data, so the calculator thread can
 * work on its snapshot without any further synchronization — the live store
 * can keep accepting new quotes during a long calculation without blocking.
 * ─────────────────────────────────────────────────────────────────────────────
 */
public class HistoricalDataStore {

    /** Maps each stock symbol to its ordered list of historical prices. */
    private final Map<String, List<Double>> priceHistory = new HashMap<>();

    /**
     * Records a new quote in the historical store.
     * Called by the producer thread — must be thread-safe.
     *
     * @param quote the quote to store
     */
    public synchronized void addQuote(StockQuote quote) {
        priceHistory
            .computeIfAbsent(quote.getSymbol(), symbol -> new ArrayList<>())
            .add(quote.getPrice());
    }

    /**
     * Returns a deep snapshot of all historical data.
     * The returned map and its lists are independent copies — safe to read
     * from any thread without holding any lock.
     *
     * @return symbol → list of prices (oldest first)
     */
    public synchronized Map<String, List<Double>> getSnapshot() {
        Map<String, List<Double>> snapshot = new HashMap<>();
        for (Map.Entry<String, List<Double>> entry : priceHistory.entrySet()) {
            // Deep copy each price list so the calculator gets a stable view
            snapshot.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return Collections.unmodifiableMap(snapshot);
    }

    /**
     * Returns the total number of quotes stored across all symbols.
     * Useful for displaying a data-count in the status bar.
     */
    public synchronized int getTotalQuoteCount() {
        int total = 0;
        for (List<Double> prices : priceHistory.values()) {
            total += prices.size();
        }
        return total;
    }

    /**
     * Clears all stored data. Called when the user resets the session.
     */
    public synchronized void clear() {
        priceHistory.clear();
    }
}