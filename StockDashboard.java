package DSA;
import javax.swing.*;
import javax.swing.border.*;
import java.awt.*;
import java.awt.event.*;
import java.util.concurrent.*;

public class StockDashboard extends JFrame {

    // ── Colours for the dark terminal aesthetic ───────────────────────────────
    private static final Color BG_DARK    = new Color(18, 18, 28);
    private static final Color BG_PANEL   = new Color(28, 28, 42);
    private static final Color FG_GREEN   = new Color(0,  220,  80);
    private static final Color FG_BLUE    = new Color(80, 180, 255);
    private static final Color FG_YELLOW  = new Color(255, 220, 60);
    private static final Color FG_WHITE   = new Color(220, 220, 230);
    private static final Color BTN_START  = new Color(0,  140,  60);
    private static final Color BTN_STOP   = new Color(180,  30,  30);
    private static final Color BTN_CALC   = new Color(30,  80, 180);
    private static final Color BTN_RESET  = new Color(80,  80,  80);

    private final BlockingQueue<StockQuote> quoteQueue = new ArrayBlockingQueue<>(200);

    /** Thread-safe historical store; shared between producer and calculator. */
    private final HistoricalDataStore dataStore = new HistoricalDataStore();

    // ── Producer thread management ────────────────────────────────────────────
    private DataFeedProducer producer;
    private Thread           producerThread;
    private volatile boolean feedRunning = false;

    // ── Calculator thread pool ────────────────────────────────────────────────
    /** Single-thread pool so only one calculation runs at a time. */
    private ExecutorService calculatorPool;

    // ── Queue drain timer (runs on EDT) ───────────────────────────────────────
    /** Polls quoteQueue every 50ms and updates the live quote display. */
    private Timer queueDrainTimer;

    // ── Statistics counters ───────────────────────────────────────────────────
    private int totalQuotesDisplayed = 0;

    // ═════════════════════════════════════════════════════════════════════════
    // GUI Components
    // ═════════════════════════════════════════════════════════════════════════

    // Buttons
    private JButton startButton;
    private JButton stopButton;
    private JButton calculateButton;
    private JButton resetButton;

    // Speed control
    private JSlider speedSlider;
    private JLabel  speedValueLabel;

    // Display areas
    private JTextArea quoteDisplayArea;
    private JTextArea indicatorDisplayArea;

    // Status and progress
    private JLabel       statusLabel;
    private JProgressBar calculationProgressBar;
    private JLabel       statsLabel;

    // ═════════════════════════════════════════════════════════════════════════
    // Constructor
    // ═════════════════════════════════════════════════════════════════════════

    public StockDashboard() {
        super("Real-Time Financial Market Dashboard");
        initComponents();
        buildLayout();
        wireEventHandlers();
        startQueueDrainTimer();

        // Handle window close: shut down all background threads gracefully
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                performShutdown();
                dispose();
                System.exit(0);
            }
        });

        setSize(1050, 720);
        setMinimumSize(new Dimension(800, 550));
        setLocationRelativeTo(null);
        setVisible(true);
    }

    // ═════════════════════════════════════════════════════════════════════════
    // GUI Construction
    // ═════════════════════════════════════════════════════════════════════════

    /** Creates and configures all Swing components. */
    private void initComponents() {

        // ── Buttons ──────────────────────────────────────────────────────────
        startButton     = makeButton("▶  Start Data Feed",       BTN_START);
        stopButton      = makeButton("■  Stop Data Feed",        BTN_STOP);
        calculateButton = makeButton("⚙  Calculate Indicators",  BTN_CALC);
        resetButton     = makeButton("↺  Reset",                 BTN_RESET);

        stopButton.setEnabled(false);
        calculateButton.setEnabled(true);

        // ── Speed slider ─────────────────────────────────────────────────────
        speedSlider = new JSlider(SwingConstants.HORIZONTAL, 100, 2000, 500);
        speedSlider.setMajorTickSpacing(500);
        speedSlider.setMinorTickSpacing(100);
        speedSlider.setPaintTicks(true);
        speedSlider.setSnapToTicks(false);
        speedSlider.setInverted(true);   // left = fast, right = slow (intuitive)
        speedSlider.setBackground(BG_PANEL);
        speedSlider.setForeground(FG_WHITE);

        speedValueLabel = styledLabel("Delay: 500 ms", FG_YELLOW, Font.PLAIN, 12);

        // ── Live quote display ────────────────────────────────────────────────
        quoteDisplayArea = new JTextArea();
        quoteDisplayArea.setEditable(false);
        quoteDisplayArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
        quoteDisplayArea.setBackground(BG_DARK);
        quoteDisplayArea.setForeground(FG_GREEN);
        quoteDisplayArea.setCaretColor(FG_GREEN);
        quoteDisplayArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        quoteDisplayArea.setText("Waiting for data feed to start...\n");

        // ── Indicator display ─────────────────────────────────────────────────
        indicatorDisplayArea = new JTextArea();
        indicatorDisplayArea.setEditable(false);
        indicatorDisplayArea.setFont(new Font("Monospaced", Font.PLAIN, 12));
        indicatorDisplayArea.setBackground(BG_DARK);
        indicatorDisplayArea.setForeground(FG_BLUE);
        indicatorDisplayArea.setCaretColor(FG_BLUE);
        indicatorDisplayArea.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        indicatorDisplayArea.setText("Press \" Calculate Indicators\" after starting the feed.\n");

        // ── Status bar ────────────────────────────────────────────────────────
        statusLabel = styledLabel("  ● Idle — ready to start", FG_WHITE, Font.PLAIN, 12);
        statusLabel.setBackground(new Color(10, 10, 18));
        statusLabel.setOpaque(true);
        statusLabel.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(60, 60, 80)),
            BorderFactory.createEmptyBorder(4, 6, 4, 6)
        ));

        // ── Progress bar ──────────────────────────────────────────────────────
        calculationProgressBar = new JProgressBar(0, 100);
        calculationProgressBar.setStringPainted(true);
        calculationProgressBar.setString("No calculation running");
        calculationProgressBar.setValue(0);
        calculationProgressBar.setBackground(BG_PANEL);
        calculationProgressBar.setForeground(new Color(60, 140, 255));
        calculationProgressBar.setBorderPainted(true);

        // ── Stats label ───────────────────────────────────────────────────────
        statsLabel = styledLabel("Quotes received: 0  |  Queue size: 0  |  History: 0", FG_WHITE, Font.PLAIN, 11);
    }

    /** Assembles all components into the JFrame layout. */
    private void buildLayout() {
        getContentPane().setBackground(BG_DARK);
        setLayout(new BorderLayout(0, 0));

        // ── NORTH: Control toolbar ────────────────────────────────────────────
        JPanel controlBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        controlBar.setBackground(BG_PANEL);
        controlBar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(60, 60, 90)));
        controlBar.add(startButton);
        controlBar.add(stopButton);
        controlBar.add(makeSeparator());
        controlBar.add(calculateButton);
        controlBar.add(resetButton);
        controlBar.add(makeSeparator());
        controlBar.add(styledLabel("Feed Speed:", FG_WHITE, Font.BOLD, 12));
        controlBar.add(speedSlider);
        controlBar.add(speedValueLabel);

        // ── CENTER: Split pane (live quotes | indicators) ─────────────────────
        JScrollPane quoteScroll = darkScrollPane(quoteDisplayArea, "Live Market Quotes");
        JScrollPane indicatorScroll = darkScrollPane(indicatorDisplayArea, "Technical Indicators");

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,
                                               quoteScroll, indicatorScroll);
        splitPane.setDividerLocation(560);
        splitPane.setResizeWeight(0.55);
        splitPane.setDividerSize(5);
        splitPane.setBackground(BG_DARK);

        // ── SOUTH: Progress + status ──────────────────────────────────────────
        JPanel bottomPanel = new JPanel(new BorderLayout(0, 2));
        bottomPanel.setBackground(BG_DARK);

        JPanel progressPanel = new JPanel(new BorderLayout(6, 0));
        progressPanel.setBackground(BG_PANEL);
        progressPanel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        progressPanel.add(styledLabel("Calculation: ", FG_WHITE, Font.PLAIN, 11), BorderLayout.WEST);
        progressPanel.add(calculationProgressBar, BorderLayout.CENTER);
        progressPanel.add(statsLabel, BorderLayout.EAST);

        bottomPanel.add(progressPanel, BorderLayout.CENTER);
        bottomPanel.add(statusLabel, BorderLayout.SOUTH);

        add(controlBar,  BorderLayout.NORTH);
        add(splitPane,   BorderLayout.CENTER);
        add(bottomPanel, BorderLayout.SOUTH);
    }

    /** Connects UI event handlers to buttons and slider. */
    private void wireEventHandlers() {
        startButton.addActionListener(e -> onStartFeed());
        stopButton .addActionListener(e -> onStopFeed());
        calculateButton.addActionListener(e -> onCalculateIndicators());
        resetButton.addActionListener(e -> onReset());

        speedSlider.addChangeListener(e -> {
            int delayMs = speedSlider.getValue();
            speedValueLabel.setText("Delay: " + delayMs + " ms");
            if (producer != null) {
                producer.setDelay(delayMs);
            }
        });
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Event Handlers (all called on EDT)
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Starts the producer background thread.
     * Called on EDT — only mutates threading state, never blocks.
     */
    private void onStartFeed() {
        if (feedRunning) return;

        feedRunning = true;
        producer    = new DataFeedProducer(quoteQueue, dataStore);
        producer.setDelay(speedSlider.getValue());

        producerThread = new Thread(producer, "StockProducerThread");
        producerThread.setDaemon(true);   // thread dies automatically if JVM exits
        producerThread.start();

        startButton.setEnabled(false);
        stopButton .setEnabled(true);

        appendQuote("══ Feed Started ══ Streaming quotes for: AAPL, GOOG, MSFT, AMZN, TSLA ══");
        updateStatus("●  Data feed active — streaming live quotes...", FG_GREEN);
    }

    /**
     * Signals the producer thread to stop cleanly.
     * Does NOT call Thread.stop() — uses a volatile flag + interrupt.
     */
    private void onStopFeed() {
        if (!feedRunning) return;

        feedRunning = false;
        if (producer != null)       producer.stop();
        if (producerThread != null) producerThread.interrupt();

        startButton.setEnabled(true);
        stopButton .setEnabled(false);

        appendQuote("══ Feed Stopped ══");
        updateStatus("■  Data feed stopped  |  " + totalQuotesDisplayed + " quotes received", FG_YELLOW);
    }

    /**
     * Submits the IndicatorCalculator to the thread pool.
     * All callback methods dispatch back to EDT via invokeLater().
     */
    private void onCalculateIndicators() {
        calculateButton.setEnabled(false);
        calculationProgressBar.setValue(0);
        calculationProgressBar.setString("Starting calculation...");
        indicatorDisplayArea.setText("Computing indicators...\n");
        updateStatus("⚙  Calculating indicators in background — GUI remains responsive...", FG_BLUE);

        // Shut down any previous calculation cleanly before starting a new one
        if (calculatorPool != null && !calculatorPool.isShutdown()) {
            calculatorPool.shutdownNow();
        }
        calculatorPool = Executors.newSingleThreadExecutor(runnable -> {
            Thread t = new Thread(runnable, "IndicatorCalculatorThread");
            t.setDaemon(true);
            return t;
        });

        IndicatorCalculator calculator = new IndicatorCalculator(
            dataStore,
            new IndicatorCalculator.CalculationCallback() {

                @Override
                public void onProgress(int percent) {
                    // MUST use invokeLater — we are on the calculator thread here
                    SwingUtilities.invokeLater(() -> {
                        calculationProgressBar.setValue(percent);
                        calculationProgressBar.setString("Calculating... " + percent + "%");
                    });
                }

                @Override
                public void onComplete(String results) {
                    SwingUtilities.invokeLater(() -> {
                        indicatorDisplayArea.setText(results);
                        calculationProgressBar.setValue(100);
                        calculationProgressBar.setString("✓ Complete");
                        calculateButton.setEnabled(true);
                        updateStatus("✓  Indicator calculation complete", FG_GREEN);
                    });
                }

                @Override
                public void onError(String errorMessage) {
                    SwingUtilities.invokeLater(() -> {
                        indicatorDisplayArea.append("\n⚠ Error: " + errorMessage + "\n");
                        calculationProgressBar.setString("Error");
                        calculateButton.setEnabled(true);
                        updateStatus("⚠  Error during calculation: " + errorMessage, new Color(255, 100, 60));
                        JOptionPane.showMessageDialog(StockDashboard.this,
                            "Indicator calculation failed:\n" + errorMessage,
                            "Calculation Error", JOptionPane.ERROR_MESSAGE);
                    });
                }
            }
        );

        calculatorPool.submit(calculator);
    }

    /** Clears all data and resets the dashboard to initial state. */
    private void onReset() {
        if (feedRunning) onStopFeed();

        dataStore.clear();
        quoteQueue.clear();
        totalQuotesDisplayed = 0;

        quoteDisplayArea.setText("Dashboard reset. Ready to start a new session.\n");
        indicatorDisplayArea.setText("Press \"Calculate Indicators\" after starting the feed.\n");
        calculationProgressBar.setValue(0);
        calculationProgressBar.setString("No calculation running");
        updateStatus("  ↺  Dashboard reset — ready", FG_WHITE);
        updateStats();
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Queue Drain Timer — runs on EDT every 50ms
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Sets up a Swing Timer to poll the quote queue on the EDT.
     *
     * WHY A TIMER INSTEAD OF A CONSUMER THREAD?
     * Using SwingUtilities.invokeLater() from a consumer thread would also work,
     * but a Swing Timer is cleaner: it naturally runs on the EDT, avoids the
     * overhead of a third thread, and batches multiple queued quotes per tick
     * to prevent GUI flooding on fast data.
     */
    private void startQueueDrainTimer() {
        queueDrainTimer = new Timer(50, e -> drainQueueOnEDT());
        queueDrainTimer.start();
    }

    /**
     * Drains up to 15 quotes per timer tick.
     * Capping per-tick prevents the GUI from stalling when quotes burst in rapidly.
     * Called exclusively on EDT — safe to update GUI directly.
     */
    private void drainQueueOnEDT() {
        StockQuote quote;
        int drained = 0;

        while ((quote = quoteQueue.poll()) != null && drained < 15) {
            appendQuote(quote.toString());
            drained++;
            totalQuotesDisplayed++;
        }

        if (drained > 0) {
            // Auto-scroll quote area to show newest entries at the bottom
            quoteDisplayArea.setCaretPosition(quoteDisplayArea.getDocument().getLength());
            updateStats();
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Graceful Shutdown
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Cleanly terminates all background threads before the JVM exits.
     *
     * SHUTDOWN ORDER:
     *   1. Stop producer (sets flag + interrupt)
     *   2. Stop queue drain timer
     *   3. Shut down calculator pool (cancel running calculation if any)
     *   4. Join producer thread with timeout
     */
    private void performShutdown() {
        // 1. Stop the producer
        if (producer != null)       producer.stop();
        if (producerThread != null) producerThread.interrupt();

        // 2. Stop the GUI timer
        if (queueDrainTimer != null) queueDrainTimer.stop();

        // 3. Shut down calculator pool — awaitTermination gives it time to finish cleanly
        if (calculatorPool != null) {
            calculatorPool.shutdownNow();
            try {
                calculatorPool.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }

        // 4. Wait for producer thread to exit (with timeout)
        if (producerThread != null && producerThread.isAlive()) {
            try {
                producerThread.join(3000);  // wait up to 3 seconds
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ═════════════════════════════════════════════════════════════════════════
    // GUI Helper Methods
    // ═════════════════════════════════════════════════════════════════════════

    /** Appends a line to the quote display. Only call from EDT. */
    private void appendQuote(String line) {
        quoteDisplayArea.append(line + "\n");
        // Trim buffer to last 1000 lines to prevent unbounded memory growth
        String text = quoteDisplayArea.getText();
        String[] lines = text.split("\n");
        if (lines.length > 1000) {
            StringBuilder trimmed = new StringBuilder();
            for (int i = lines.length - 900; i < lines.length; i++) {
                trimmed.append(lines[i]).append("\n");
            }
            quoteDisplayArea.setText(trimmed.toString());
        }
    }

    /** Updates the status bar. Safe to call from any thread. */
    private void updateStatus(String message, Color colour) {
        Runnable update = () -> {
            statusLabel.setText("  " + message);
            statusLabel.setForeground(colour);
        };
        if (SwingUtilities.isEventDispatchThread()) {
            update.run();
        } else {
            SwingUtilities.invokeLater(update);
        }
    }

    /** Refreshes the statistics footer label. Call from EDT. */
    private void updateStats() {
        statsLabel.setText(String.format(
            "Shown: %,d  |  Queue: %d  |  History: %,d",
            totalQuotesDisplayed,
            quoteQueue.size(),
            dataStore.getTotalQuoteCount()
        ));
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Swing component factory helpers (keep buildLayout() readable)
    // ─────────────────────────────────────────────────────────────────────────

    private JButton makeButton(String text, Color bgColour) {
        JButton btn = new JButton(text);
        btn.setBackground(bgColour);
        btn.setForeground(Color.WHITE);
        btn.setFocusPainted(false);
        btn.setBorderPainted(false);
        btn.setFont(new Font("SansSerif", Font.BOLD, 12));
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.setPreferredSize(new Dimension(170, 32));
        return btn;
    }

    private JLabel styledLabel(String text, Color fg, int style, int size) {
        JLabel lbl = new JLabel(text);
        lbl.setForeground(fg);
        lbl.setFont(new Font("SansSerif", style, size));
        return lbl;
    }

    private JScrollPane darkScrollPane(JTextArea area, String title) {
        JScrollPane sp = new JScrollPane(area);
        sp.setBorder(BorderFactory.createTitledBorder(
            BorderFactory.createLineBorder(new Color(60, 60, 90)),
            title,
            TitledBorder.LEFT,
            TitledBorder.TOP,
            new Font("SansSerif", Font.BOLD, 12),
            FG_WHITE
        ));
        sp.setBackground(BG_DARK);
        sp.getViewport().setBackground(BG_DARK);
        return sp;
    }

    private JSeparator makeSeparator() {
        JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
        sep.setPreferredSize(new Dimension(1, 28));
        sep.setForeground(new Color(80, 80, 100));
        return sep;
    }

    // ═════════════════════════════════════════════════════════════════════════
    // Main entry point
    // ═════════════════════════════════════════════════════════════════════════

    /**
     * Application entry point.
     * GUI creation is marshalled onto the EDT as required by Swing's
     * single-threaded rule — all Swing components must be created and
     * accessed only from the Event Dispatch Thread.
     */
    public static void main(String[] args) {
        // Set system look-and-feel for better native integration
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Fall back to default Metal L&F if system L&F unavailable
        }

        // Schedule GUI creation on the Event Dispatch Thread (Swing thread-safety rule)
        SwingUtilities.invokeLater(() -> new StockDashboard());
    }
}