import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Immutable data model representing a single stock price quote.
 * Instances are created by the producer thread and consumed by the GUI thread.
 * Being immutable, no synchronization is needed when sharing across threads.
 */
public class StockQuote {

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    private final String symbol;
    private final double price;
    private final LocalDateTime timestamp;

    /**
     * Creates a new quote with the current timestamp.
     *
     * @param symbol the stock ticker (e.g. "AAPL")
     * @param price  the simulated market price
     */
    public StockQuote(String symbol, double price) {
        this.symbol    = symbol;
        this.price     = price;
        this.timestamp = LocalDateTime.now();
    }

    /** @return the stock ticker symbol */
    public String getSymbol() { return symbol; }

    /** @return the quoted price */
    public double getPrice() { return price; }

    /** @return when this quote was generated */
    public LocalDateTime getTimestamp() { return timestamp; }

    /**
     * Returns a formatted string suitable for display in the live-quote area.
     * Format: [HH:mm:ss.SSS]  SYMBOL  $000.00
     */
    @Override
    public String toString() {
        return String.format("[%s]  %-6s  $%,.2f",
                timestamp.format(TIME_FORMAT), symbol, price);
    }
}