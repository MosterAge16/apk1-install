import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 生成 APK.1 安装器的各密度启动图标 PNG（绿底圆角 + 白色下载箭头 + 橙色「1」角标）。
 * 用法：java IconGen <res目录>
 */
public class IconGen {

    private static final String[][] DENSITIES = {
            {"mdpi", "48"}, {"hdpi", "72"}, {"xhdpi", "96"},
            {"xxhdpi", "144"}, {"xxxhdpi", "192"},
    };

    public static void main(String[] args) throws Exception {
        File resDir = new File(args[0]);
        for (String[] d : DENSITIES) {
            int size = Integer.parseInt(d[1]);
            File dir = new File(resDir, "mipmap-" + d[0]);
            dir.mkdirs();
            File out = new File(dir, "ic_launcher.png");
            ImageIO.write(draw(size), "png", out);
            System.out.println("生成 " + out);
        }
    }

    private static BufferedImage draw(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        float s = size / 48f;
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            // 绿色渐变圆角底
            g.setPaint(new GradientPaint(0, 0, new Color(0x43A047), 0, size, new Color(0x2E7D32)));
            g.fill(new RoundRectangle2D.Float(1 * s, 1 * s, 46 * s, 46 * s, 10 * s, 10 * s));

            // 白色下载箭头（杆 + 三角头）
            g.setColor(Color.WHITE);
            g.fillRect(Math.round(21 * s), Math.round(10 * s),
                    Math.round(6 * s), Math.round(15 * s));
            Polygon head = new Polygon(
                    new int[]{Math.round(12 * s), Math.round(36 * s), Math.round(24 * s)},
                    new int[]{Math.round(25 * s), Math.round(25 * s), Math.round(37 * s)},
                    3);
            g.fillPolygon(head);

            // 托盘
            g.setStroke(new BasicStroke(3.2f * s, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(Math.round(14 * s), Math.round(41 * s), Math.round(34 * s), Math.round(41 * s));

            // 橙色「1」角标（完全落在圆角方块内，避开右上圆角弧）
            float bx = 26 * s, by = 6 * s, bd = 12 * s;
            g.setColor(new Color(0xFFB300));
            g.fillOval(Math.round(bx), Math.round(by), Math.round(bd), Math.round(bd));
            g.setColor(Color.WHITE);
            Font font = new Font(Font.SANS_SERIF, Font.BOLD, Math.round(9 * s));
            g.setFont(font);
            FontMetrics fm = g.getFontMetrics();
            String t = "1";
            float tx = bx + (bd - fm.stringWidth(t)) / 2f;
            float ty = by + (bd - (fm.getAscent() + fm.getDescent())) / 2f + fm.getAscent();
            g.drawString(t, tx, ty);
        } finally {
            g.dispose();
        }
        return img;
    }
}
