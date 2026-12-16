import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Draws preview.png of the overview face, with sample values, for the face pickers on the watch and the phone.
 * The same layout numbers as gen_watchface_xml.py, and the circle as GlucoseCircleRenderer draws it.
 *
 * Usage: java -Djava.awt.headless=true FacePreview.java <output folder>
 */
public class FacePreview {

    static final int FACE = 450;
    static final int CIRCLE = 260, CX = 225, CY = 192;
    static final double UNIT = CIRCLE / 150.0;

    static final Color IN_RANGE = new Color(0x00FF00);
    static final Color LOOP_CLOSED = new Color(0x00C03E);
    static final Color SMB = new Color(0x67DFE8);
    static final Color IOB = new Color(0x64B5F6);
    static final Color COB = new Color(0xFFA74D);
    static final Color MUTED = new Color(0xCAC4D0);
    static final Color GREY = new Color(0xA8A8A8);

    public static void main(String[] args) throws Exception {
        File out = new File(args[0]);
        out.mkdirs();
        ImageIO.write(face(), "png", new File(out, "preview.png"));
    }

    static BufferedImage face() {
        BufferedImage img = new BufferedImage(FACE, FACE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setColor(Color.BLACK);
        g.fill(new Ellipse2D.Double(0, 0, FACE, FACE));

        text(g, "10:08", CX, 12 + 48, 48, Font.PLAIN, Color.WHITE);
        circle(g);
        text(g, "IOB", 70 + 75, 306 + 20, 19, Font.BOLD, IOB);
        text(g, "1.25U", 70 + 75, 330 + 38, 38, Font.BOLD, Color.WHITE);
        text(g, "COB", 230 + 75, 306 + 20, 19, Font.BOLD, COB);
        text(g, "0g", 230 + 75, 330 + 38, 38, Font.BOLD, Color.WHITE);
        insulinNow(g, 385);
        edgeBar(g, true, 0.25, "50+U");
        edgeBar(g, false, 0.62, "62%");
        g.dispose();
        return img;
    }

    /** The overview's BG circle: ring with the trend, running-mode arrow, SMB mark and the texts. */
    static void circle(Graphics2D g) {
        circleShapes(g);
        // Delta, BG and age, as the renderer stacks them
        text(g, "+0.1", CX, CY - 40, (int) (17 * UNIT), Font.BOLD, MUTED);
        text(g, "7.2", CX, CY + 28, (int) (50 * UNIT), Font.BOLD, IN_RANGE);
        text(g, "2m ago", CX, CY + 58, (int) (17 * UNIT), Font.PLAIN, MUTED);
    }

    /** The ring with the trend, the running-mode arrow and the SMB mark. */
    static void circleShapes(Graphics2D g) {
        double stroke = 8 * UNIT;
        double radius = (126 * UNIT - stroke) / 2;
        // The ring leaves the arrow's place free: 229° for 259°, clockwise from 3 o'clock
        g.setStroke(new BasicStroke((float) stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(IN_RANGE.getRed(), IN_RANGE.getGreen(), IN_RANGE.getBlue(), 77));
        g.draw(arc(radius, 229, 259));
        // Flat trend, as TrendMark: a bright piece on the right, and the ring rises to a point there
        g.setColor(IN_RANGE);
        g.draw(arc(radius, -20, 40));
        double outer = radius + stroke / 2, tip = outer + stroke, from = outer - stroke / 4;
        Path2D point = new Path2D.Double();
        double a0 = Math.toRadians(-20), a1 = Math.toRadians(20);
        point.moveTo(CX + outer * Math.cos(a0), CY + outer * Math.sin(a0));
        point.quadTo(CX + (outer + stroke * 0.55) * Math.cos(a0 / 2), CY + (outer + stroke * 0.55) * Math.sin(a0 / 2), CX + tip, CY);
        point.quadTo(CX + (outer + stroke * 0.55) * Math.cos(a1 / 2), CY + (outer + stroke * 0.55) * Math.sin(a1 / 2), CX + outer * Math.cos(a1), CY + outer * Math.sin(a1));
        point.lineTo(CX + from * Math.cos(a1), CY + from * Math.sin(a1));
        point.lineTo(CX + from * Math.cos(a0), CY + from * Math.sin(a0));
        point.closePath();
        g.fill(point);
        // The running-mode arrow: dashes that grow toward the head, as RunningModeRing
        double arrowRadius = 59 * UNIT;
        double angle = 140, end = 208;
        while (end - angle > 2) {
            double t = (angle - 140) / (end - 140);
            double dashEnd = Math.min(angle + 3 + 5 * t, end);
            g.setStroke(new BasicStroke((float) ((1.5 + 4.5 * t) * UNIT), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(LOOP_CLOSED.getRed(), LOOP_CLOSED.getGreen(), LOOP_CLOSED.getBlue(), (int) ((0.35 + 0.65 * t) * 255)));
            g.draw(arc(arrowRadius, angle, dashEnd - angle));
            angle = dashEnd + 4 - 2.5 * t;
        }
        double rad = Math.toRadians(208);
        double bx = CX + arrowRadius * Math.cos(rad), by = CY + arrowRadius * Math.sin(rad);
        double ax = -Math.sin(rad), ay = Math.cos(rad), cx = Math.cos(rad), cy = Math.sin(rad);
        Path2D arrowHead = new Path2D.Double();
        arrowHead.moveTo(bx + ax * 9 * UNIT, by + ay * 9 * UNIT);
        arrowHead.lineTo(bx + cx * 6 * UNIT, by + cy * 6 * UNIT);
        arrowHead.lineTo(bx - cx * 6 * UNIT, by - cy * 6 * UNIT);
        arrowHead.closePath();
        g.setColor(LOOP_CLOSED);
        g.fill(arrowHead);
        // SMB at the arrow's tail, pointing up
        double sr = Math.toRadians(145);
        double sx = CX + 67 * UNIT * Math.cos(sr), sy = CY + 67 * UNIT * Math.sin(sr), sh = 6 * UNIT;
        Path2D smb = new Path2D.Double();
        smb.moveTo(sx, sy - sh);
        smb.lineTo(sx + sh, sy + sh * 0.8);
        smb.lineTo(sx - sh, sy + sh * 0.8);
        smb.closePath();
        g.setColor(SMB);
        g.fill(smb);
    }

    /** The insulin-now line, centred as InsulinNowRenderer draws it: the icon, the temp basal, the SMB in blue. */
    static void insulinNow(Graphics2D g, int top) {
        Color iconColor = IOB;
        Color textColor = new Color(0xE6E6E6);
        Font main = new Font(Font.SANS_SERIF, Font.PLAIN, 24);
        Font extra = new Font(Font.SANS_SERIF, Font.BOLD, 24);
        String rate = "0%", smb = "+0.40 U";
        int rateWidth = g.getFontMetrics(main).stringWidth(rate);
        int smbWidth = g.getFontMetrics(extra).stringWidth(smb);
        double total = 32 + 8 + rateWidth + 7 + smbWidth;
        double x = CX - total / 2;
        int baseline = top + 18 + 9;
        Path2D icon = new Path2D.Double();
        icon.moveTo(2, 21); icon.lineTo(2, 17);
        icon.curveTo(4.5, 17, 6.5, 15, 8.5, 13.5); icon.curveTo(10, 12.4, 11.5, 12, 13, 12);
        icon.lineTo(13, 21); icon.closePath();
        icon.moveTo(18.5, 3); icon.lineTo(23, 9); icon.lineTo(20, 9); icon.lineTo(20, 21);
        icon.lineTo(17, 21); icon.lineTo(17, 9); icon.lineTo(14, 9); icon.closePath();
        Graphics2D ig = (Graphics2D) g.create();
        ig.translate(x, top + 2);
        ig.scale(32 / 24.0, 32 / 24.0);
        ig.setColor(iconColor);
        ig.fill(icon);
        ig.dispose();
        x += 40;
        g.setFont(main);
        g.setColor(textColor);
        g.drawString(rate, (float) x, baseline);
        x += rateWidth + 7;
        g.setFont(extra);
        g.setColor(iconColor);
        g.drawString(smb, (float) x, baseline);
    }

    /**
     * A side bar at the edge, as gen_watchface_xml.py draws it: a thick arc filled from the bottom up by [share],
     * a mark for the icon over its top end and [value] along the edge under its bottom end, read from the bottom up.
     */
    static void edgeBar(Graphics2D g, boolean left, double share, String value) {
        double r = 209, lo = left ? 256 : 66, span = 38;
        double bottom = left ? 256 : 104, top = left ? 294 : 66;
        g.setStroke(new BasicStroke(13, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0x262626));
        g.draw(edgeArc(r, lo, span));
        g.setColor(new Color(0xBDBDBD));
        if (left) g.draw(edgeArc(r, bottom, span * share));
        else g.draw(edgeArc(r, bottom - span * share, span * share));
        double iconAt = left ? top + 8.5 : top - 8.5;
        double ix = 225 + 208 * Math.sin(Math.toRadians(iconAt)), iy = 225 - 208 * Math.cos(Math.toRadians(iconAt));
        g.setColor(GREY);
        g.fill(new Ellipse2D.Double(ix - 8, iy - 8, 16, 16));
        // The value, turned to run along the edge, from the bottom up
        // Next to the bar: the text starts or ends where the bar ends
        double textAt = left ? bottom - 5.5 - 6 : bottom + 5.5 + 6;
        double tx = 225 + 200 * Math.sin(Math.toRadians(textAt)), ty = 225 - 200 * Math.cos(Math.toRadians(textAt));
        Graphics2D tg = (Graphics2D) g.create();
        tg.translate(tx, ty);
        // Along the circle counter-clockwise, the letters' tops to the centre, as TextCircular draws it
        tg.rotate(Math.toRadians(textAt - 180));
        tg.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 21));
        tg.setColor(new Color(0xB0B0B0));
        FontMetrics m = tg.getFontMetrics();
        tg.drawString(value, -m.stringWidth(value) / 2f, 14);
        tg.dispose();
    }

    /** An arc around the face's centre, [start] and [sweep] clockwise from 12 o'clock as Watch Face Format counts. */
    static Arc2D edgeArc(double radius, double start, double sweep) {
        return new Arc2D.Double(225 - radius, 225 - radius, 2 * radius, 2 * radius, 90 - start, -sweep, Arc2D.OPEN);
    }

    static Arc2D arc(double radius, double start, double sweep) {
        // Arc2D counts counter-clockwise from 3 o'clock; the renderer clockwise
        return new Arc2D.Double(CX - radius, CY - radius, 2 * radius, 2 * radius, -start, -sweep, Arc2D.OPEN);
    }

    /** Text centred on [cx], with its baseline at [baseline]. */
    static void text(Graphics2D g, String s, int cx, int baseline, int size, int style, Color color) {
        g.setFont(new Font(Font.SANS_SERIF, style, size));
        FontMetrics m = g.getFontMetrics();
        g.setColor(color);
        g.drawString(s, cx - m.stringWidth(s) / 2f, baseline);
    }
}
