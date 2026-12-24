package opensuite.intruder;

import opensuite.ui.Ui;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.List;

/** Numeric payloads, sequential or random, in decimal or hexadecimal. */
class NumbersGenerator extends AbstractGenerator {

    private final JTextField from = Ui.shortField("1");
    private final JTextField to   = Ui.shortField("100");
    private final JTextField step = Ui.shortField("1");
    private final JRadioButton sequential = Ui.radio("sequential", true);
    private final JRadioButton random     = Ui.radio("random", false);
    private final JRadioButton decimal     = Ui.radio("decimal", true);
    private final JRadioButton hex         = Ui.radio("hex", false);
    private final JPanel panel;

    NumbersGenerator() {
        ButtonGroup order = new ButtonGroup();
        order.add(sequential); order.add(random);
        ButtonGroup radix = new ButtonGroup();
        radix.add(decimal); radix.add(hex);

        DocumentListener dl = new DocumentListener() {
            public void insertUpdate(DocumentEvent e)  { fire(); }
            public void removeUpdate(DocumentEvent e)  { fire(); }
            public void changedUpdate(DocumentEvent e) { fire(); }
        };
        from.getDocument().addDocumentListener(dl);
        to.getDocument().addDocumentListener(dl);
        step.getDocument().addDocumentListener(dl);

        panel = Ui.vbox(
                Ui.form("From:", from, "To:", to, "Step:", step),
                Ui.row(sequential, random),
                Ui.row(decimal, hex));
    }

    private double d(JTextField f, double def) {
        try { return Double.parseDouble(f.getText().trim()); } catch (Exception e) { return def; }
    }

    @Override public String label() { return " numbers"; }
    @Override public String description() { return "Numbers in a range, in order or at random, written in decimal or hex."; }
    @Override public JComponent config() { return panel; }

    private NumberRange range() {
        return new NumberRange(d(from, 0), d(to, 0), d(step, 1), random.isSelected(), hex.isSelected());
    }

    @Override public int count() { return range().count(); }

    @Override public List<String> generate() { return range().list(); }
}
