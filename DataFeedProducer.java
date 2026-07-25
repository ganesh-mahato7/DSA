import java.util.Random;
import java.util.concurrent.BlockingQueue;

/**
 * Simulates a live stock market data feed by continuously generating
 * random price quotes and placing them onto a shared BlockingQueue.
 *
 * CONCURRENCY ROLE: Producer in the Producer-Consumer pattern.
 * ─────────────────────────────────────────────────────────────────────────────
 * This Runnable runs on a dedicated background thread (named
 * "StockProducerThread"). It is the ONLY writer to the quoteQueue from the
 * production side. The GUI's drain timer is the only reader.
 *
 * STOPPING SAFELY:
 *   • The outer loop checks `running` on each iteration.
 *   • Thread.sleep() throws InterruptedException when the thread is interrupted
 *     on shutdown; we catch it, clear the flag, and exit cleanly.
 *   • We never call Thread.stop() — that is unsafe and deprecated.
 *
 * SPEED CONTROL:
 *   • `delayMs` is declared volatile so that the GUI thread's slider update
 *     is immediately visible to this thread without any lock.
 * ─────────────────────────────────────────────────────────────────────────────
 */
public class DataFeedProducer implements Runnable {

    // ── Simulated market symbols and their starting prices ──────────────────
    private static final String[] SYMBOLS     = {"AAPL", "GOOG", "MSFT", "AMZN", "TSLA"};
    private static final double[] BASE_PRICES = {182.50, 141.80, 378.90, 174.60, 248.30};

    // Maximum price movement per tick (±%)
    private static final double MAX_SWING_PCT = 0.008;  // 0.8% per tick

    // ── Shared resources (passed in by the main window) ──────────────────────
    private final BlockingQueue<StockQuote> quoteQueue;
    private final HistoricalDataStore       dataStore;

    // ── Internal state ────────────────────────────────────────────────────────
    private volatile boolean running  = true;
    private volatile int     delayMs  = 500;   // inter-quote delay in milliseconds

    /** Simulated running prices — start from the base values */
    private final double[] currentPrices;
    private final Random   random = new Random();

    /** Tracks how many quotes were dropped due to a full queue */
    private int droppedQuoteCount = 0;

    /**
     * @param quoteQueue the bounded thread-safe queue shared with the GUI consumer
     * @param dataStore  the historical store where each quote is also archived
     */
    public DataFeedProducer(BlockingQueue<StockQuote> quoteQueue,
                            HistoricalDataStore dataStore) {
        this.quoteQueue    = quoteQueue;
        this.dataStore     = dataStore;
        this.currentPrices = BASE_PRICES.clone();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Runnable entry point
    // ─────────────────────────────────────────────────────────────────────────

    @Override
    public void run() {
        while (running) {
            try {
                StockQuote quote = generateNextQuote();

                // offer() returns false (non-blocking) if queue is full — log as dropped
                boolean accepted = quoteQueue.offer(quote);
                if (!accepted) {
                    droppedQuoteCount++;
                }

                // Always record in history, even if dropped from queue
                dataStore.addQuote(quote);

                Thread.sleep(delayMs);

            } catch (InterruptedException e) {
                // Interrupted during sleep — this is our shutdown signal
                Thread.currentThread().interrupt();  // restore interrupted flag
                break;
            }
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Private helpers
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Selects a random symbol and applies a small random walk to its price.
     * Prices are clamped at $1.00 to prevent going negative.
     */
    private StockQuote generateNextQuote() {
        int symbolIndex = random.nextInt(SYMBOLS.length);

        // Random walk: price moves up or down by up to MAX_SWING_PCT each tick
        double swingFraction = (random.nextDouble() * 2.0 - 1.0) * MAX_SWING_PCT;
        currentPrices[symbolIndex] *= (1.0 + swingFraction);
        currentPrices[symbolIndex]  = Math.max(1.00, currentPrices[symbolIndex]);

        return new StockQuote(SYMBOLS[symbolIndex], currentPrices[symbolIndex]);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Control methods — called from the GUI (EDT)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Signals the producer loop to exit on its next iteration.
     * Safe to call from any thread.
     */
    public void stop() {
        running = false;
    }

    /**
     * Adjusts how frequently quotes are generated.
     * The volatile keyword ensures the producing thread sees this change
     * immediately without needing a synchronized block.
     *
     * @param ms delay in milliseconds between quotes (100–2000 typical)
     */
    public void setDelay(int ms) {
        delayMs = Math.max(50, ms);  // enforce minimum 50ms to prevent saturation
    }

    /** @return number of quotes dropped because the queue was full */
    public int getDroppedQuoteCount() {
        return droppedQuoteCount;
    }
}