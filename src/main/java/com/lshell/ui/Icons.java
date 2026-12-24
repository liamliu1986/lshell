package com.lshell.ui;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

/**
 * Small vector icon set drawn with Java2D so the desktop UI has crisp,
 * consistent icons without shipping an icon font or raster assets.
 * All paths are authored on a 24x24 grid.
 */
public final class Icons {

    private Icons() {
    }

    public static Icon of(String name, int size, Color color) {
        return new VectorIcon(name, size, color);
    }

    public static Icon of(String name, int size) {
        return new VectorIcon(name, size, Theme.TEXT_MUTED);
    }

    private record VectorIcon(String name, int size, Color color) implements Icon {
        @Override
        public int getIconWidth() {
            return size;
        }

        @Override
        public int getIconHeight() {
            return size;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.translate(x, y);
                double s = size / 24.0;
                g2.scale(s, s);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(color);
                g2.setStroke(new BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                draw(name, g2);
            } finally {
                g2.dispose();
            }
        }
    }

    private static void draw(String name, Graphics2D g) {
        switch (name) {
            case "plus" -> {
                line(g, 12, 5, 12, 19);
                line(g, 5, 12, 19, 12);
            }
            case "minus" -> line(g, 5, 12, 19, 12);
            case "search" -> {
                circle(g, 11, 11, 7);
                line(g, 16.2, 16.2, 21, 21);
            }
            case "download" -> {
                line(g, 12, 3, 12, 15);
                poly(g, 7, 10, 12, 15, 17, 10);
                poly(g, 4, 16, 4, 20, 20, 20, 20, 16);
            }
            case "upload" -> {
                line(g, 12, 16, 12, 4);
                poly(g, 7, 9, 12, 4, 17, 9);
                poly(g, 4, 16, 4, 20, 20, 20, 20, 16);
            }
            case "edit" -> {
                line(g, 12, 20, 21, 20);
                Path2D p = new Path2D.Double();
                p.moveTo(16.5, 3.5);
                p.lineTo(20.5, 7.5);
                p.lineTo(7.5, 20.5);
                p.lineTo(3.5, 21);
                p.lineTo(4, 17);
                p.closePath();
                g.draw(p);
            }
            case "trash" -> {
                line(g, 3, 6, 21, 6);
                Path2D p = new Path2D.Double();
                p.moveTo(19, 6);
                p.lineTo(19, 20);
                p.curveTo(19, 21.1, 18.1, 22, 17, 22);
                p.lineTo(7, 22);
                p.curveTo(5.9, 22, 5, 21.1, 5, 20);
                p.lineTo(5, 6);
                g.draw(p);
                poly(g, 9, 6, 9, 4, 15, 4, 15, 6);
                line(g, 10, 11, 10, 17);
                line(g, 14, 11, 14, 17);
            }
            case "settings" -> {
                line(g, 4, 21, 4, 14);
                line(g, 4, 10, 4, 3);
                line(g, 12, 21, 12, 12);
                line(g, 12, 8, 12, 3);
                line(g, 20, 21, 20, 16);
                line(g, 20, 12, 20, 3);
                circle(g, 4, 12, 2);
                circle(g, 12, 10, 2);
                circle(g, 20, 14, 2);
            }
            case "sparkles" -> {
                Path2D star = new Path2D.Double();
                star.moveTo(11, 3);
                star.lineTo(13.2, 8.8);
                star.lineTo(19, 11);
                star.lineTo(13.2, 13.2);
                star.lineTo(11, 19);
                star.lineTo(8.8, 13.2);
                star.lineTo(3, 11);
                star.lineTo(8.8, 8.8);
                star.closePath();
                g.draw(star);
                line(g, 19, 3, 19, 7);
                line(g, 17, 5, 21, 5);
                line(g, 19, 17, 19, 21);
                line(g, 17, 19, 21, 19);
            }
            case "activity" -> {
                poly(g, 2.5, 12, 7, 12, 9.5, 6, 13, 18, 15.5, 12, 21.5, 12);
            }
            case "terminal" -> {
                poly(g, 4, 17, 10, 11, 4, 5);
                line(g, 12, 19, 20, 19);
            }
            case "x" -> {
                line(g, 6, 6, 18, 18);
                line(g, 18, 6, 6, 18);
            }
            case "check" -> poly(g, 4.5, 12.5, 9.5, 17.5, 19.5, 7);
            case "alert" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(12, 3);
                p.lineTo(22, 20);
                p.lineTo(2, 20);
                p.closePath();
                g.draw(p);
                line(g, 12, 9, 12, 14);
            }
            case "alert-dot" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(12, 3);
                p.lineTo(22, 20);
                p.lineTo(2, 20);
                p.closePath();
                g.draw(p);
                line(g, 12, 9, 12, 14);
                dot(g, 12, 17);
            }
            case "info" -> {
                circle(g, 12, 12, 9);
                line(g, 12, 11, 12, 16);
                dot(g, 12, 8);
            }
            case "send" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(22, 2);
                p.lineTo(11, 13);
                p.moveTo(22, 2);
                p.lineTo(15, 22);
                p.lineTo(11, 13);
                p.lineTo(2, 9);
                p.closePath();
                g.draw(p);
            }
            case "copy" -> {
                roundRect(g, 9, 9, 12, 12, 2);
                Path2D p = new Path2D.Double();
                p.moveTo(5, 15);
                p.lineTo(4, 15);
                p.lineTo(3, 14);
                p.lineTo(3, 5);
                p.curveTo(3, 3.5, 4.5, 2, 6, 2);
                p.lineTo(14, 2);
                p.lineTo(16, 4);
                p.lineTo(16, 5);
                g.draw(p);
            }
            case "refresh" -> {
                Path2D p = new Path2D.Double();
                p.append(new java.awt.geom.Arc2D.Double(3, 3, 18, 18, 40, 290, java.awt.geom.Arc2D.OPEN), false);
                g.draw(p);
                poly(g, 16.5, 3, 21, 3, 21, 7.5);
            }
            case "key" -> {
                circle(g, 7.5, 15.5, 3.8);
                line(g, 10.4, 12.8, 20, 3.2);
                poly(g, 15, 8, 18, 11);
                poly(g, 18, 5, 21, 8);
            }
            case "server" -> {
                roundRect(g, 2, 3, 20, 7, 2);
                roundRect(g, 2, 14, 20, 7, 2);
                line(g, 6, 6.5, 6.1, 6.5);
                line(g, 6, 17.5, 6.1, 17.5);
                line(g, 10, 6.5, 18, 6.5);
                line(g, 10, 17.5, 18, 17.5);
            }
            case "arrow-right" -> {
                line(g, 4, 12, 20, 12);
                poly(g, 14, 6, 20, 12, 14, 18);
            }
            case "arrow-left" -> {
                line(g, 20, 12, 4, 12);
                poly(g, 10, 6, 4, 12, 10, 18);
            }
            case "chevron-down" -> poly(g, 6, 9, 12, 15, 18, 9);
            case "chevron-up" -> poly(g, 6, 15, 12, 9, 18, 15);
            case "chevron-right" -> poly(g, 9, 6, 15, 12, 9, 18);
            case "chat" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(21, 15);
                p.curveTo(21, 16.7, 19.7, 18, 18, 18);
                p.lineTo(8, 18);
                p.lineTo(4, 22);
                p.lineTo(4, 6);
                p.curveTo(4, 4.3, 5.3, 3, 7, 3);
                p.lineTo(18, 3);
                p.curveTo(19.7, 3, 21, 4.3, 21, 6);
                p.closePath();
                g.draw(p);
            }
            case "shield" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(12, 22);
                p.lineTo(20, 18);
                p.lineTo(20, 12);
                p.lineTo(20, 5);
                p.lineTo(12, 2);
                p.lineTo(4, 5);
                p.lineTo(4, 12);
                p.lineTo(4, 18);
                p.closePath();
                g.draw(p);
            }
            case "file" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(6, 2);
                p.lineTo(14, 2);
                p.lineTo(20, 8);
                p.lineTo(20, 20);
                p.curveTo(20, 21.1, 19.1, 22, 18, 22);
                p.lineTo(6, 22);
                p.curveTo(4.9, 22, 4, 21.1, 4, 20);
                p.lineTo(4, 4);
                p.curveTo(4, 2.9, 4.9, 2, 6, 2);
                p.closePath();
                g.draw(p);
                poly(g, 14, 2, 14, 8, 20, 8);
            }
            case "folder" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(3, 20);
                p.lineTo(3, 6);
                p.curveTo(3, 5, 4, 4, 5, 4);
                p.lineTo(9, 4);
                p.lineTo(11, 6);
                p.lineTo(19, 6);
                p.curveTo(20, 6, 21, 7, 21, 8);
                p.lineTo(21, 18);
                p.curveTo(21, 19, 20, 20, 19, 20);
                p.closePath();
                g.draw(p);
            }
            case "play" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(6, 4);
                p.lineTo(20, 12);
                p.lineTo(6, 20);
                p.closePath();
                g.draw(p);
            }
            case "loader" -> {
                Path2D p = new Path2D.Double();
                p.append(new java.awt.geom.Arc2D.Double(3, 3, 18, 18, 90, 270, java.awt.geom.Arc2D.OPEN), false);
                g.draw(p);
            }
            case "panel-right" -> {
                roundRect(g, 3, 4, 18, 16, 2);
                line(g, 15, 4, 15, 20);
            }
            case "eye" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(2, 12);
                p.curveTo(5, 6, 8, 5, 12, 5);
                p.curveTo(16, 5, 19, 6, 22, 12);
                p.curveTo(19, 18, 16, 19, 12, 19);
                p.curveTo(8, 19, 5, 18, 2, 12);
                p.closePath();
                g.draw(p);
                circle(g, 12, 12, 3);
            }
            case "power" -> {
                line(g, 12, 2, 12, 12);
                Path2D p = new Path2D.Double();
                p.append(new java.awt.geom.Arc2D.Double(4, 5, 16, 16, -55, 290, java.awt.geom.Arc2D.OPEN), false);
                g.draw(p);
            }
            case "rocket" -> {
                Path2D p = new Path2D.Double();
                p.moveTo(12, 15);
                p.lineTo(9, 12);
                p.curveTo(9, 6, 12, 3, 18, 2);
                p.curveTo(19, 8, 18, 12, 14, 15);
                p.closePath();
                g.draw(p);
                circle(g, 14.3, 7.7, 1.8);
                poly(g, 9, 12, 5, 12, 4, 16, 8, 15);
                poly(g, 14, 15, 14, 19, 10, 20, 11, 16);
                line(g, 7, 17, 4, 21);
            }
            case "dot" -> {
                g.fill(new Ellipse2D.Double(8, 8, 8, 8));
            }
            case "circle-check" -> {
                circle(g, 12, 12, 9);
                poly(g, 8, 12.5, 11, 15.5, 16, 9.5);
            }
            case "circle-x" -> {
                circle(g, 12, 12, 9);
                line(g, 9, 9, 15, 15);
                line(g, 15, 9, 9, 15);
            }
            case "clock" -> {
                circle(g, 12, 12, 9);
                poly(g, 12, 7, 12, 12, 15.5, 14);
            }
            case "link" -> {
                Path2D a = new Path2D.Double();
                a.moveTo(10, 13.5);
                a.curveTo(11.5, 15, 14, 15, 15.5, 13.5);
                a.lineTo(19, 10);
                a.curveTo(21, 8, 21, 5, 19, 3);
                a.curveTo(17, 1, 14, 1, 12, 3);
                a.lineTo(10, 5);
                g.draw(a);
                Path2D b = new Path2D.Double();
                b.moveTo(14, 10.5);
                b.curveTo(12.5, 9, 10, 9, 8.5, 10.5);
                b.lineTo(5, 14);
                b.curveTo(3, 16, 3, 19, 5, 21);
                b.curveTo(7, 23, 10, 23, 12, 21);
                b.lineTo(14, 19);
                g.draw(b);
            }
            case "minus-circle" -> {
                circle(g, 12, 12, 9);
                line(g, 8, 12, 16, 12);
            }
            default -> {
                // Fallback: small rounded square so an unknown icon is still visible.
                roundRect(g, 5, 5, 14, 14, 3);
            }
        }
    }

    private static void line(Graphics2D g, double x1, double y1, double x2, double y2) {
        g.draw(new java.awt.geom.Line2D.Double(x1, y1, x2, y2));
    }

    private static void poly(Graphics2D g, double... coords) {
        Path2D p = new Path2D.Double();
        p.moveTo(coords[0], coords[1]);
        for (int i = 2; i < coords.length; i += 2) {
            p.lineTo(coords[i], coords[i + 1]);
        }
        g.draw(p);
    }

    private static void circle(Graphics2D g, double cx, double cy, double r) {
        g.draw(new Ellipse2D.Double(cx - r, cy - r, r * 2, r * 2));
    }

    private static void dot(Graphics2D g, double cx, double cy) {
        g.fill(new Ellipse2D.Double(cx - 1.3, cy - 1.3, 2.6, 2.6));
    }

    private static void roundRect(Graphics2D g, double x, double y, double w, double h, double arc) {
        g.draw(new RoundRectangle2D.Double(x, y, w, h, arc * 2, arc * 2));
    }
}
