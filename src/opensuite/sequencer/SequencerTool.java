package opensuite.sequencer;

import opensuite.ui.SystemClipboard;
import opensuite.core.Bytes;
import opensuite.core.Debug;
import opensuite.core.HttpClient;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.SuiteContext;
import opensuite.core.ToolModule;
import opensuite.ui.Ui;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sequencer: collects a sample of session tokens (by manual load or by live
 * capture of a repeated request) and performs real statistical randomness
 * analysis on them -- per-character Shannon entropy and the FIPS 140-2
 * bit-level test battery -- presenting results in a separate window.
 */
public class SequencerTool implements ToolModule {

    private SuiteContext ctx;

    private int analysisCounter = 0;
    private int captureCounter = 0;

    // ---- manual load state ----
    private final List<String> manualTokens = new ArrayList<>();
    private TokenTableModel manualModel;
    private JLabel manualLoaded, manualShortest, manualLongest;

    // ---- live capture state ----
    private volatile HttpService baseService;
    private volatile HttpMessage baseRequest;
    private volatile HttpMessage baseResponse;
    private JComboBox<String> cookieCombo;
    private JComboBox<String> formCombo;
    private JRadioButton rCookie, rForm, rManual;
    private JTextField startDelim, endDelim;
    private JTextField threadsField, throttleField;
    private JButton startCaptureButton;
    private JLabel captureStatus;
    private volatile boolean capturing;

    /** What a live capture keeps: a token longer than this is not one (a page came back instead), and the capture stops at this many. */
    static final int MOST_TOKEN_CHARS = 8192, MOST_TOKENS = 100_000;

    /** The token if it is short enough to be one, else null. */
    static String capturable(String token) {
        return token != null && token.length() <= MOST_TOKEN_CHARS ? token : null;
    }
    private final List<Thread> captureThreads = new ArrayList<>();
    private final List<String> liveTokens = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger liveRequests = new AtomicInteger();
    private final AtomicInteger liveErrors = new AtomicInteger();
    private AnalysisWindow liveWindow;

    // ---- options ----
    private JCheckBox optCount, optTransitions, optMonobit, optPoker, optRuns, optLongRun;
    private JCheckBox optChiSquare, optSerial, optCompression;

    // cached tab components
    private JComponent liveTab, manualTab, optionsTab;

    public SequencerTool() {
        optionsTab = buildOptions();
        manualTab = buildManualLoad();
        liveTab = buildLiveCapture();
    }

    @Override public String name() { return "sequencer"; }
    @Override public boolean alwaysTabbed() { return true; }

    @Override public Tab[] tabs() {
        return new Tab[] {
            new Tab("Live capture", liveTab),
            new Tab("Manual load", manualTab),
            new Tab("Sequencer settings", opensuite.ui.SettingsDialog.launcher(ctx, "Sequencer", "Sequencer settings",
                    "The randomness tests applied to captured tokens are configured under "
                    + "Settings > Sequencer.")),
        };
    }

    @Override public void init(SuiteContext ctx) {
        this.ctx = ctx;
        opensuite.ui.SettingsDialog.register("Sequencer", () -> optionsTab);
        ctx.registerSink("sequencer", (svc, req, resp, cap) ->
            SwingUtilities.invokeLater(() -> receive(svc, req, resp)));
    }

    @Override public void shutdown() {
        capturing = false;
    }

    // ---- the requests sent here, listed for live capture ----

    private record Received(HttpService svc, HttpMessage req, HttpMessage resp) {}

    private JTable requestTable;
    private RequestListModel requestModel;

    private static final class RequestListModel extends javax.swing.table.AbstractTableModel {
        private final List<Received> rows = new ArrayList<>();
        private final String[] cols = {"#", "Host", "Request"};
        void add(Received r) { rows.add(r); fireTableRowsInserted(rows.size() - 1, rows.size() - 1); }
        void remove(int i) { if (i >= 0 && i < rows.size()) { rows.remove(i); fireTableDataChanged(); } }
        void clear() { rows.clear(); fireTableDataChanged(); }
        Received at(int i) { return (i >= 0 && i < rows.size()) ? rows.get(i) : null; }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return cols.length; }
        @Override public String getColumnName(int c) { return cols[c]; }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Integer.class : String.class; }
        @Override public Object getValueAt(int r, int c) {
            Received x = rows.get(r);
            return switch (c) {
                case 0 -> r + 1;
                case 1 -> x.svc() == null ? "" : x.svc().url();
                default -> x.req() == null ? "" : x.req().startLine();
            };
        }
    }

    /** Make the chosen request the one a live capture will replay. */
    private void selectReceived(int viewRow) {
        Received r = viewRow < 0 ? null : requestModel.at(requestTable.convertRowIndexToModel(viewRow));
        baseService = r == null ? null : r.svc();
        baseRequest = r == null ? null : r.req();
        baseResponse = r == null ? null : r.resp();
        populateCombos(baseResponse);
        startCaptureButton.setEnabled(baseRequest != null && baseService != null);
    }

    // ================================================================
    //  options tab
    // ================================================================

    private JComponent buildOptions() {
        optCount       = Ui.check("Count", true);
        optTransitions = Ui.check("Transitions", true);
        optMonobit     = Ui.check("FIPS monobit", true);
        optPoker       = Ui.check("FIPS poker", true);
        optRuns        = Ui.check("FIPS runs", true);
        optLongRun     = Ui.check("FIPS long run", true);
        optSpectral    = Ui.check("Spectral", true);
        optSerial      = Ui.check("Correlation", true);
        optCompression = Ui.check("Compression", true);
        optChiSquare   = Ui.check("Chi-square", true);
        if (threadsField == null) threadsField = Ui.shortField("5");
        if (throttleField == null) throttleField = Ui.shortField("0");

        // "Ignore tokens whose length deviates by [5] characters", on one line.
        optIgnoreLength.setBorder(null);
        JPanel ignore = line(22, optIgnoreLength, 5, deviationField, 5, opensuite.ui.Sections.caption("characters"));
        // The two fields above stand in the same column as this one.
        int column = optIgnoreLength.getPreferredSize().width;
        JLabel threadsLabel = opensuite.ui.Sections.caption("Number of threads:");
        JLabel throttleLabel = opensuite.ui.Sections.caption("Throttle between requests (milliseconds):");
        threadsLabel.setPreferredSize(new Dimension(column, Ui.tall(22)));
        throttleLabel.setPreferredSize(new Dimension(column, Ui.tall(22)));

        ButtonGroup pad = new ButtonGroup();
        pad.add(padStart);
        pad.add(padEnd);
        padStart.setBorder(null);
        padEnd.setBorder(null);
        JPanel padRow = line(16, Ui.label("Pad short tokens at:"), 5, padStart, 5, padEnd);
        JPanel padWith = line(22, Ui.label("Pad with (single character or 2-digit ASCII hex code):"), 5, padCharField);

        // The bit-level tests stand in two columns.
        JPanel bitTests = new JPanel(new GridBagLayout());
        bitTests.setOpaque(false);
        JCheckBox[][] columns = { { optMonobit, optPoker, optRuns, optLongRun }, { optSpectral, optSerial, optCompression, optChiSquare } };
        GridBagConstraints gc = new GridBagConstraints();
        gc.anchor = GridBagConstraints.LINE_START;
        for (int col = 0; col < columns.length; col++) {
            for (int row = 0; row < columns[col].length; row++) {
                JCheckBox box = columns[col][row];
                box.setBorder(Ui.pad(0, 2, 0, 0));
                box.setPreferredSize(new Dimension(box.getPreferredSize().width, Ui.tall(20)));
                gc.gridx = col;
                gc.gridy = row;
                gc.insets = new Insets(0, 0, row < columns[col].length - 1 ? 5 : 0, col == 0 ? 42 : 0);
                bitTests.add(box, gc);
            }
        }

        opensuite.ui.OptionsPage page = new opensuite.ui.OptionsPage();
        page.section("Live capture",
                Ui.note("How the live capture sends its requests and collects tokens."),
                line(22, threadsLabel, 5, threadsField),
                line(22, throttleLabel, 5, throttleField),
                ignore);
        page.section("Token handling",
                Ui.note("How tokens are prepared before they are analysed."),
                padRow, padWith, optBase64);
        page.section("Token analysis",
                Ui.note("Which kinds of analysis Sequencer carries out."),
                optCount, optTransitions,
                opensuite.ui.Sections.gap(5),
                opensuite.ui.Sections.text("The options below choose the analyses carried out at the bit level."),
                opensuite.ui.Sections.gap(5),
                bitTests);
        return page;
    }

    /** Components on one line of the given height, with gaps between them: height, component, gap, component, ... */
    private static JPanel line(int height, Object... parts) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setOpaque(false);
        int width = 0;
        for (Object o : parts) {
            Component c = o instanceof Integer gap ? Box.createHorizontalStrut(gap) : (Component) o;
            if (c instanceof JComponent jc) jc.setAlignmentY(Component.CENTER_ALIGNMENT);
            width += c.getPreferredSize().width;
            p.add(c);
        }
        p.setPreferredSize(new Dimension(width, Ui.tall(height)));   // rows grow with the font
        return p;
    }

    // Token handling and the extra tests, set on the Settings page.
    private JCheckBox optSpectral;
    private final JCheckBox optIgnoreLength = Ui.check("Ignore tokens whose length deviates by", true);
    private final JTextField deviationField = Ui.shortField("5");
    private final JRadioButton padStart = Ui.radio("Start", true);
    private final JRadioButton padEnd = Ui.radio("End", false);
    private final JTextField padCharField = Ui.shortField("0");
    private final JCheckBox optBase64 = Ui.check("Base64-decode before analyzing", false);

    private java.util.Set<TokenAnalysis.Test> chosenTests() {
        java.util.Set<TokenAnalysis.Test> out = java.util.EnumSet.noneOf(TokenAnalysis.Test.class);
        Map.of(optCount, TokenAnalysis.Test.COUNT,
                optTransitions, TokenAnalysis.Test.TRANSITIONS,
                optMonobit, TokenAnalysis.Test.MONOBIT,
                optPoker, TokenAnalysis.Test.POKER,
                optRuns, TokenAnalysis.Test.RUNS,
                optLongRun, TokenAnalysis.Test.LONG_RUN,
                optSpectral, TokenAnalysis.Test.SPECTRAL,
                optChiSquare, TokenAnalysis.Test.CHI_SQUARE,
                optSerial, TokenAnalysis.Test.SERIAL,
                optCompression, TokenAnalysis.Test.COMPRESSION).forEach((box, test) -> { if (box.isSelected()) out.add(test); });
        return out;
    }

    /**
     * The sample as the analysis sees it: decoded from Base64 if asked, without
     * the tokens whose length strays too far from the commonest length, and
     * with the short ones padded out to the longest.
     */
    private List<String> prepare(List<String> raw) {
        return TokenAnalysis.prepare(raw, optBase64.isSelected(), optIgnoreLength.isSelected() ? parseInt(deviationField.getText(), 5) : -1,
                padStart.isSelected(), TokenAnalysis.padChar(padCharField.getText()));
    }

    // ================================================================
    //  manual load tab
    // ================================================================

    private JComponent buildManualLoad() {
        JButton analyse = Ui.primaryButton("Analyze now", "Run the statistical analysis on the loaded tokens");
        JButton paste = Ui.button("Paste", "Add tokens from the clipboard, one per line");
        JButton load  = Ui.button("Load ...", "Add tokens from a file, one per line");
        JButton clear = Ui.button("Clear", "Remove every loaded token");

        // The three counts: names in one column, values in the next.
        manualLoaded   = Ui.label("0");
        manualShortest = Ui.label("");
        manualLongest  = Ui.label("");
        JPanel counters = new JPanel(new GridBagLayout());
        counters.setOpaque(false);
        GridBagConstraints gc = new GridBagConstraints();
        gc.anchor = GridBagConstraints.LINE_START;
        String[] names = { "Tokens loaded:", "Shortest:", "Longest:" };
        JLabel[] values = { manualLoaded, manualShortest, manualLongest };
        for (int r = 0; r < 3; r++) {
            gc.gridy = r;
            gc.gridx = 0; gc.insets = new Insets(0, 0, r < 2 ? 5 : 0, 12);
            counters.add(Ui.label(names[r]), gc);
            gc.gridx = 1; gc.insets = new Insets(0, 0, r < 2 ? 5 : 0, 0);
            counters.add(values[r], gc);
        }

        manualModel = new TokenTableModel(manualTokens);
        JTable table = new JTable(manualModel);
        Ui.styleTable(table);
        table.setTableHeader(null);
        table.setFont(Ui.MONO);
        JScrollPane list = Ui.scroll(table);
        list.setPreferredSize(new Dimension(240, 100));

        JPanel head = opensuite.ui.Sections.section("Manual load",
                "Load a sample of tokens you already have, and run the statistical analysis on it.",
                analyse, opensuite.ui.Sections.gap(10), counters);
        head.setBorder(Ui.pad(8, opensuite.ui.Sections.MARGIN, 15, opensuite.ui.Sections.MARGIN));

        // The list runs to the foot of the page, with its buttons beside it.
        JLabel arrow = new JLabel(opensuite.ui.Glyphs.play(9, opensuite.ui.Theme.TAB_TEXT_ON));
        JPanel listRow = new JPanel(new BorderLayout(2, 0));
        listRow.setOpaque(false);
        listRow.add(list, BorderLayout.CENTER);
        listRow.add(arrow, BorderLayout.EAST);
        JPanel row = new JPanel(new BorderLayout(opensuite.ui.Sections.ROW_GAP, 0));
        row.setOpaque(false);
        row.add(Ui.buttonColumn(paste, load, clear), BorderLayout.WEST);
        row.add(listRow, BorderLayout.CENTER);
        JPanel rowWrap = new JPanel(new BorderLayout());
        rowWrap.setOpaque(false);
        rowWrap.setBorder(Ui.pad(0, opensuite.ui.Sections.MARGIN + opensuite.ui.Sections.GUTTER, 10, 0));
        rowWrap.add(row, BorderLayout.WEST);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(opensuite.ui.Theme.BG);
        panel.add(head, BorderLayout.NORTH);
        panel.add(rowWrap, BorderLayout.CENTER);

        load.addActionListener(e -> loadFromFile());
        paste.addActionListener(e -> pasteTokens());
        clear.addActionListener(e -> { manualTokens.clear(); refreshManual(); });
        analyse.addActionListener(e -> analyseManual());

        refreshManual();
        return panel;
    }

    private void loadFromFile() {
        JFileChooser fc = new opensuite.ui.FileChooser();
        fc.setDialogTitle("load tokens");
        if (fc.showOpenDialog(ctx == null ? null : ctx.frame()) != JFileChooser.APPROVE_OPTION) return;
        List<String> loaded = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(fc.getSelectedFile()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isEmpty()) loaded.add(line);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(panelAnchor(), "Could not read file: " + ex.getMessage(),
                "error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        manualTokens.addAll(loaded);
        refreshManual();
    }

    private void pasteTokens() {
        String text = SystemClipboard.text();
        if (text == null) return;
        for (String line : Bytes.lines(text)) {
            if (!line.isEmpty()) manualTokens.add(line);
        }
        refreshManual();
    }

    private void refreshManual() {
        manualModel.fireTableDataChanged();
        // The lengths are blank until there is a token to measure.
        manualLoaded.setText(String.valueOf(manualTokens.size()));
        manualShortest.setText(manualTokens.isEmpty() ? "" : String.valueOf(TokenAnalysis.shortest(manualTokens)));
        manualLongest.setText(manualTokens.isEmpty() ? "" : String.valueOf(TokenAnalysis.longest(manualTokens)));
    }

    private void analyseManual() {
        if (manualTokens.size() < 100) {
            JOptionPane.showMessageDialog(panelAnchor(),
                "At least 100 tokens must be loaded", "error", JOptionPane.ERROR_MESSAGE);
            return;
        }
        analysisCounter++;
        String id = "[manual load analysis #" + analysisCounter + "]";
        AnalysisWindow w = new AnalysisWindow("sequencer " + id, false);
        w.setTokens(new ArrayList<>(manualTokens));
        w.setVisible(true);
    }

    private Component panelAnchor() {
        return ctx == null ? null : ctx.frame();
    }

    // ================================================================
    //  live capture tab
    // ================================================================

    private JComponent buildLiveCapture() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(Ui.pad(10, 10, 10, 10));

        // --- Select live capture request ---
        requestModel = new RequestListModel();
        requestTable = new JTable(requestModel);
        Ui.styleTable(requestTable);
        Ui.distributeWidths(requestTable, 74, 75, Ui.wide(420) - 151);
        requestTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        requestTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) selectReceived(requestTable.getSelectedRow());
        });
        requestTable.setToolTipText("Find a request in the application that returns the token whose randomness you want to test, and send it here");
        JScrollPane reqScroll = Ui.scroll(requestTable);
        // This list is held to a fixed, narrow width with the start
        // arrow beside it, rather than stretching it across the whole tab.
        JButton remove = Ui.button("Remove", "Remove the selected request");
        JButton clearReq = Ui.button("Clear", "Remove every request");
        remove.addActionListener(e -> {
            int r = requestTable.getSelectedRow();
            if (r >= 0) requestModel.remove(requestTable.convertRowIndexToModel(r));
            selectReceived(requestTable.getSelectedRow());
        });
        clearReq.addActionListener(e -> { requestModel.clear(); selectReceived(-1); });
        JComponent reqRow = opensuite.ui.Sections.besideTable(Ui.buttonColumn(remove, clearReq),
                opensuite.ui.Sections.withArrow(reqScroll, 420, 150));

        startCaptureButton = Ui.primaryButton("Start live capture", "Start sampling tokens from the selected request");
        startCaptureButton.setFont(Ui.BOLD);
        startCaptureButton.setEnabled(false);
        startCaptureButton.addActionListener(e -> toggleCapture());
        captureStatus = Ui.label(" ");
        JPanel startRow = Ui.row(startCaptureButton, captureStatus);

        // The thread and throttle fields live on the Settings page.
        if (threadsField == null) threadsField = Ui.shortField("5");
        if (throttleField == null) throttleField = Ui.shortField("0");
        panel.setBorder(null);
        panel.add(opensuite.ui.Sections.page(
            opensuite.ui.Sections.section("Select live capture request",
                "Requests sent here from other tools can be used for a live capture. Pick the request, set the options below, then click \"Start live capture\".",
                reqRow, opensuite.ui.Sections.gap(20), startRow),
            opensuite.ui.Sections.section("Token location within response",
                "Mark where in the response the token appears.",
                buildTokenLocation())), BorderLayout.CENTER);
        return panel;
    }

    private JComponent buildTokenLocation() {
        rCookie = Ui.radio("Cookie:", false);
        rForm   = Ui.radio("Form field:", false);
        rManual = Ui.radio("Custom location:", true);
        ButtonGroup g = new ButtonGroup();
        g.add(rCookie); g.add(rForm); g.add(rManual);
        rCookie.setEnabled(false);
        rManual.setEnabled(false);
        rForm.setEnabled(false);
        for (JRadioButton r : new JRadioButton[] { rCookie, rForm, rManual }) r.setToolTipText("Choose a request above first");

        cookieCombo = Ui.combo(new String[0]);
        formCombo   = Ui.combo(new String[0]);
        cookieCombo.setEnabled(false);
        formCombo.setEnabled(false);
        startDelim = Ui.field("");
        endDelim   = Ui.field("");
        startDelim.setToolTipText("The token starts after this expression");
        endDelim.setToolTipText("The token ends at this delimiter");
        JTextField customSummary = Ui.field("");
        customSummary.setEditable(false);
        JButton configure = Ui.button("Configure", "Define the expressions that delimit the token");
        configure.addActionListener(e -> {
            JPanel f = Ui.form("Starts after:", startDelim, "Ends at:", endDelim);
            f.setBorder(Ui.pad(10, 10, 10, 10));
            if (JOptionPane.showConfirmDialog(this.liveTab, f, "Custom token location", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION)
                customSummary.setText(startDelim.getText().isEmpty() && endDelim.getText().isEmpty() ? "" : "after \"" + startDelim.getText() + "\" until \"" + endDelim.getText() + "\"");
        });
        JPanel custom = Ui.row(customSummary, configure);

        // The two choosers are as wide as the custom-location row, so the three
        // controls share one right edge as well as one left edge.
        customSummary.setColumns(0);   // a column count would override the width set below
        for (JComponent c : new JComponent[] { cookieCombo, formCombo, customSummary })
            c.setPreferredSize(new Dimension(Ui.em(314) + 3, Ui.tall(22)));
        JPanel form = Ui.form(rCookie, Ui.natural(cookieCombo), rForm, Ui.natural(formCombo), rManual, custom);
        JPanel panel = new JPanel(new BorderLayout());
        panel.setOpaque(false);
        panel.add(form, BorderLayout.WEST);
        return panel;
    }

    /** "send to sequencer" lands here: list the request and select it. */
    private void receive(HttpService svc, HttpMessage req, HttpMessage resp) {
        requestModel.add(new Received(svc, req, resp));
        int last = requestTable.convertRowIndexToView(requestModel.getRowCount() - 1);
        requestTable.setRowSelectionInterval(last, last);
    }

    private void populateCombos(HttpMessage resp) {
        List<String> cookies = new ArrayList<>();
        List<String> forms = new ArrayList<>();
        if (resp != null) {
            for (String line : resp.headerLines()) {
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Set-Cookie")) {
                    String nv = line.substring(c + 1).trim();
                    int semi = nv.indexOf(';');
                    if (semi >= 0) nv = nv.substring(0, semi);
                    if (!nv.isEmpty()) cookies.add(nv.trim());
                }
            }
            forms.addAll(formFields(resp.bodyText()));
        }
        cookieCombo.setModel(new DefaultComboBoxModel<>(cookies.toArray(new String[0])));
        formCombo.setModel(new DefaultComboBoxModel<>(forms.toArray(new String[0])));

        boolean hasCookies = !cookies.isEmpty();
        boolean hasForms = !forms.isEmpty();
        rCookie.setEnabled(hasCookies);
        cookieCombo.setEnabled(hasCookies);
        rForm.setEnabled(hasForms);
        formCombo.setEnabled(hasForms);
        // The custom location is offered once there is a request to take it from.
        if (rManual != null) rManual.setEnabled(baseRequest != null);
        // Why a choice is greyed, for whoever looks for the reason.
        String why = baseRequest == null ? "Choose a request above first" : resp == null ? "The request has no response" : null;
        rCookie.setToolTipText(hasCookies ? null : why != null ? why : "The response sets no cookie");
        rForm.setToolTipText(hasForms ? null : why != null ? why : "The response has no form field");
        if (rManual != null) rManual.setToolTipText(baseRequest == null ? why : null);
    }

    private static final Pattern NAME_ATTR = attrPattern("name");
    private static final Pattern VALUE_ATTR = attrPattern("value");

    private static Pattern attrPattern(String attr) {
        return Pattern.compile("(?<![\\w-])" + attr + "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))",
            Pattern.CASE_INSENSITIVE);
    }

    /**
     * The "name=value" of each named input in an HTML body. Each tag is cut at
     * its next '>' and only that slice is parsed, so the scan stays linear: a
     * body of unclosed tags would otherwise be rescanned to its end per tag.
     */
    static List<String> formFields(String body) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int at = indexOfInput(body, from);
            if (at < 0) break;
            int end = body.indexOf('>', at);
            // No '>' left, so no later tag can close either.
            if (end < 0) break;
            String tag = body.substring(at, end);
            from = end + 1;
            String name = attr(NAME_ATTR, tag);
            if (name == null || name.isEmpty()) continue;
            String value = attr(VALUE_ATTR, tag);
            out.add(name + "=" + (value == null ? "" : value));
        }
        return out;
    }

    /** Index of the next "<input" not followed by a name character, or -1. */
    private static int indexOfInput(String s, int from) {
        int i = from;
        while ((i = s.indexOf('<', i)) >= 0) {
            if (s.regionMatches(true, i + 1, "input", 0, 5)) {
                int n = i + 6;
                if (n >= s.length() || !Character.isLetterOrDigit(s.charAt(n))) return i;
            }
            i++;
        }
        return -1;
    }

    private static String attr(Pattern p, String tag) {
        Matcher m = p.matcher(tag);
        if (!m.find()) return null;
        for (int g = 1; g <= 3; g++) if (m.group(g) != null) return m.group(g);
        return null;
    }

    private void toggleCapture() {
        if (capturing) {
            stopCapture();
        } else {
            startCapture();
        }
    }

    private void startCapture() {
        if (baseRequest == null || baseService == null) return;
        liveTokens.clear();
        liveRequests.set(0);
        liveErrors.set(0);
        capturing = true;
        startCaptureButton.setText("Stop live capture");

        captureCounter++;
        String id = "[live capture #" + captureCounter + ": "
            + (baseService == null ? "?" : baseService.host()) + "]";
        liveWindow = new AnalysisWindow("sequencer " + id, true);
        liveWindow.setVisible(true);

        int threads = parseInt(threadsField.getText(), 5);
        final long throttle = parseInt(throttleField.getText(), 0);

        final HttpService svc = baseService;
        final HttpMessage req = baseRequest.copy();
        final boolean useCookie = rCookie.isSelected();
        final String cookieName = useCookie ? nameOf(stringOf(cookieCombo.getSelectedItem())) : null;
        final String start = startDelim.getText();
        final String end = endDelim.getText();

        captureThreads.clear();
        for (int i = 0; i < Math.max(1, threads); i++) {
            Thread t = new Thread(() -> captureLoop(svc, req, useCookie, cookieName, start, end, throttle),
                "sequencer-capture-" + i);
            t.setDaemon(true);
            captureThreads.add(t);
            t.start();
        }
        updateCaptureStatus();
    }

    private void captureLoop(HttpService svc, HttpMessage req, boolean useCookie,
                             String cookieName, String start, String end, long throttle) {
        HttpClient client = new HttpClient();
        HttpClient.Options opt = new HttpClient.Options();
        opt.updateContentLength = false;
        opt.session = ctx.sessions();
        opt.sessionTool = "sequencer";
        while (capturing) {
            if (liveTokens.size() >= MOST_TOKENS) { SwingUtilities.invokeLater(this::stopCapture); break; }
            HttpClient.Result r = client.send(svc, req, opt);
            ctx.trafficLog().record("sequencer", svc, req, r.response);
            liveRequests.incrementAndGet();
            if (r.ok()) {
                String token = capturable(extractToken(r.response, useCookie, cookieName, start, end));
                if (token != null && !token.isEmpty()) {
                    liveTokens.add(token);
                    onTokenCaptured();
                }
            } else {
                liveErrors.incrementAndGet();
            }
            if (throttle > 0) {
                try { Thread.sleep(throttle); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    private String extractToken(HttpMessage resp, boolean useCookie,
                                String cookieName, String start, String end) {
        if (resp == null) return null;
        if (useCookie && cookieName != null && !cookieName.isEmpty()) {
            for (String line : resp.headerLines()) {
                int c = line.indexOf(':');
                if (c > 0 && line.substring(0, c).trim().equalsIgnoreCase("Set-Cookie")) {
                    String nv = line.substring(c + 1).trim();
                    int semi = nv.indexOf(';');
                    if (semi >= 0) nv = nv.substring(0, semi);
                    int eq = nv.indexOf('=');
                    if (eq > 0 && nv.substring(0, eq).trim().equals(cookieName)) {
                        return nv.substring(eq + 1).trim();
                    }
                }
            }
            return null;
        }
        // delimiter-based extraction
        String text = Bytes.str(resp.raw());
        int from = 0;
        if (start != null && !start.isEmpty()) {
            int s = text.indexOf(start);
            if (s < 0) return null;
            from = s + start.length();
        }
        int to;
        if (end != null && !end.isEmpty()) {
            to = text.indexOf(end, from);
            if (to < 0) return null;
        } else {
            to = text.length();
        }
        if (to <= from) return null;
        return text.substring(from, to);
    }

    private void onTokenCaptured() {
        final int count = liveTokens.size();
        SwingUtilities.invokeLater(() -> {
            updateCaptureStatus();
            if (liveWindow != null && (count % 20 == 0 || count < 20)) {
                liveWindow.setTokens(new ArrayList<>(liveTokens));
            }
        });
    }

    private void stopCapture() {
        capturing = false;
        startCaptureButton.setText("Start live capture");
        for (Thread t : captureThreads) t.interrupt();
        captureThreads.clear();
        if (liveWindow != null) liveWindow.setTokens(new ArrayList<>(liveTokens));
        updateCaptureStatus();
    }

    private void updateCaptureStatus() {
        captureStatus.setText("live capture (" + liveTokens.size() + " tokens)   requests: "
            + liveRequests.get() + "   errors: " + liveErrors.get());
    }

    // ================================================================
    //  analysis window
    // ================================================================

    private class AnalysisWindow extends JFrame {
        private final boolean live;
        private final JTextArea summaryArea = resultArea();
        private final JTextArea charArea = resultArea();
        private final JTextArea bitArea = resultArea();
        private List<String> tokens = new ArrayList<>();

        AnalysisWindow(String title, boolean live) {
            super(title);
            this.live = live;
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
            setSize(1000, 600);
            setLocationByPlatform(true);

            JTabbedPane tabs = new JTabbedPane();
            tabs.addTab("summary", Ui.scroll(summaryArea));
            tabs.addTab("character-level analysis", Ui.scroll(charArea));
            tabs.addTab("bit-level analysis", Ui.scroll(bitArea));
            setContentPane(tabs);
        }

        void setTokens(List<String> t) {
            this.tokens = t;
            recompute();
        }

        /** One analysis runs at a time; a request that arrives meanwhile is answered by one more run when it ends, on the newest tokens. */
        private final java.util.concurrent.atomic.AtomicBoolean analysing = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile boolean again;

        private void recompute() {
            if (!analysing.compareAndSet(false, true)) { again = true; return; }
            final List<String> snapshot = new ArrayList<>(tokens);
            new Thread(() -> {
                try {
                    List<String> sample = prepare(snapshot);
                    java.util.Set<TokenAnalysis.Test> tests = chosenTests();
                    String summary = TokenAnalysis.summary(sample, live ? "live capture analysis" : "manual load analysis");
                    String chars = TokenAnalysis.characters(sample, tests);
                    String bits = TokenAnalysis.bits(sample, tests);
                    SwingUtilities.invokeLater(() -> {
                        summaryArea.setText(summary);
                        summaryArea.setCaretPosition(0);
                        charArea.setText(chars);
                        charArea.setCaretPosition(0);
                        bitArea.setText(bits);
                        bitArea.setCaretPosition(0);
                    });
                } catch (Exception e) {
                    Debug.error("token analysis failed", e);
                    SwingUtilities.invokeLater(() ->
                            summaryArea.setText("analysis failed: " + e.getMessage()));
                } finally {
                    analysing.set(false);
                    if (again) { again = false; recompute(); }
                }
            }, "sequencer-analysis").start();
        }

    }

    private static JTextArea resultArea() {
        JTextArea a = new JTextArea();
        a.setFont(Ui.MONO);
        a.setEditable(false);
        a.setText("collecting tokens...");
        return a;
    }

    // ================================================================
    //  helpers
    // ================================================================

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static String stringOf(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String nameOf(String nameValue) {
        int eq = nameValue.indexOf('=');
        return eq >= 0 ? nameValue.substring(0, eq).trim() : nameValue.trim();
    }

    // ================================================================
    //  token table model
    // ================================================================

    private static class TokenTableModel extends AbstractTableModel {
        private final List<String> data;
        TokenTableModel(List<String> data) { this.data = data; }
        @Override public int getRowCount() { return data.size(); }
        @Override public int getColumnCount() { return 1; }
        @Override public String getColumnName(int c) { return ""; }
        @Override public Object getValueAt(int r, int c) { return data.get(r); }
        @Override public boolean isCellEditable(int r, int c) { return false; }
    }
}
