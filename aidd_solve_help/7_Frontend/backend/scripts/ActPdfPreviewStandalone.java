import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Быстрый превью layout акта без Spring. */
public class ActPdfPreviewStandalone {
    static final float MARGIN = 44f;
    static final float[] FOREST = {62f / 255f, 132f / 255f, 101f / 255f};
    static final float[] MINT = {76f / 255f, 221f / 255f, 198f / 255f};
    static final float[] INK = {26f / 255f, 31f / 255f, 28f / 255f};
    static final float[] MUTED = {92f / 255f, 107f / 255f, 99f / 255f};
    static final float[] LINE = {213f / 255f, 224f / 255f, 218f / 255f};
    static final float[] CARD = {240f / 255f, 247f / 255f, 244f / 255f};
    static final float[] WHITE = {1f, 1f, 1f};
    static final float[] BLACK = {0f, 0f, 0f};

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args.length > 0 ? args[0] : "handover-act-preview.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDFont font = loadFont(doc);
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            float pageW = page.getMediaBox().getWidth();
            float pageH = page.getMediaBox().getHeight();
            float contentW = pageW - 2 * MARGIN;
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
                cs.addRect(0, pageH - 8f, pageW, 8f);
                cs.fill();

                float y = pageH - MARGIN - 4f;
                float iconSize = 40f;
                drawAppMark(cs, font, MARGIN, y, iconSize);
                String word = "Nadoo";
                float wordSize = 14f;
                float wordW = font.getStringWidth(word) / 1000 * wordSize;
                float wordX = MARGIN + Math.max(0f, (iconSize - wordW) / 2f);
                float wordY = y - iconSize - 14f;
                boldText(cs, font, word, wordSize, wordX, wordY, BLACK);
                float metaY = y - 2f;
                metaY = block(cs, font, 9, MARGIN + contentW * 0.48f, metaY, contentW * 0.52f, MUTED, List.of(
                        "Оператор платформы",
                        "ИП Губкин Михаил Александрович",
                        "ИНН 190402023103 | ОГРНИП 321237500415088",
                        "nadoohelp@mail.ru | nadoo.ru"));
                y = Math.min(wordY - 12f, metaY - 10f);
                rule(cs, y, pageW);
                y -= 16f;

                text(cs, font, "Акт приёма-передачи имущества", 16, MARGIN, y, INK);
                y -= 18f;
                y = block(cs, font, 9, MARGIN, y, contentW, MUTED, List.of(
                        "К Типовому договору аренды между пользователями платформы Nadoo"));
                y -= 8f;

                String chip = "Сделка № 96E4A1E3  |  02.12.2026 10:58 МСК";
                float tw = font.getStringWidth(chip) / 1000 * 9.5f;
                float boxW = tw + 20f;
                float boxH = 24f;
                cs.setNonStrokingColor(CARD[0], CARD[1], CARD[2]);
                cs.addRect(MARGIN, y - boxH + 4f, boxW, boxH);
                cs.fill();
                text(cs, font, chip, 9.5f, MARGIN + 10f, y - 12f, FOREST);
                y -= boxH + 16f;

                float gap = 12f;
                float colW = (contentW - gap) / 2f;
                float leftBottom = card(cs, font, MARGIN, y, colW, List.of(
                        "СТОРОНЫ", "Арендодатель", "Иванов Пётр Сергеевич", "", "Арендатор", "Сидорова Анна Игоревна"));
                float rightBottom = card(cs, font, MARGIN + colW + gap, y, colW, List.of(
                        "УСЛОВИЯ", "Предмет", "Дрель Bosch Professional GSB 13 RE", "",
                        "Период аренды: 800 руб.", "Залог: 5000 руб.",
                        "Способ получения: самовывоз", "Фактический срок аренды: 1 ч 6 мин"));
                y = Math.min(leftBottom, rightBottom) - 18f;

                text(cs, font, "ЧТО ПОДТВЕРДИЛИ СТОРОНЫ", 8.5f, MARGIN, y, FOREST);
                y -= 14f;
                y = block(cs, font, 10, MARGIN, y, contentW, INK, List.of(
                        "1. Арендодатель передал, а Арендатор принял указанное имущество во временное владение и пользование.",
                        "2. Стороны провели визуальный осмотр. Загруженные фотографии - неотъемлемая часть акта.",
                        "3. Подтверждение передачи в приложении Nadoo - подписание электронного акта ПЭП."));
                y -= 12f;

                text(cs, font, "ПОДПИСИ СТОРОН | ПЭП", 8.5f, MARGIN, y, FOREST);
                y -= 14f;
                stamp(cs, font, MARGIN, y, colW, "АРЕНДОДАТЕЛЬ", "Иванов Пётр Сергеевич", "02.12.2026 10:58 | передача");
                stamp(cs, font, MARGIN + colW + gap, y, colW, "АРЕНДАТОР", "Сидорова Анна Игоревна", "02.12.2026 11:00 | получение");
                y -= 86f;
                rule(cs, y, pageW);
                y -= 12f;
                block(cs, font, 8.5f, MARGIN, y, contentW, MUTED, List.of(
                        "Документ сформирован автоматически платформой Nadoo. Оператор не является стороной договора аренды."));
            }
            Files.createDirectories(out.getParent() == null ? Path.of(".") : out.getParent());
            doc.save(out.toFile());
            System.out.println("Wrote " + out.toAbsolutePath());
        }
    }

    static float card(PDPageContentStream cs, PDFont font, float x, float top, float w, List<String> lines) throws Exception {
        float pad = 12f;
        List<String> rows = new ArrayList<>();
        for (String raw : lines) {
            if (raw.isEmpty()) {
                rows.add("");
                continue;
            }
            float size = (raw.equals("СТОРОНЫ") || raw.equals("УСЛОВИЯ")) ? 8f
                    : (raw.equals("Арендодатель") || raw.equals("Арендатор") || raw.equals("Предмет") ? 8.5f : 10f);
            for (String line : wrap(font, size, raw, w - pad * 2)) {
                rows.add(size + "|" + line);
            }
        }
        float h = 24f;
        for (String r : rows) {
            h += r.isEmpty() ? 6f : 13.5f;
        }
        cs.setNonStrokingColor(CARD[0], CARD[1], CARD[2]);
        cs.addRect(x, top - h + 4f, w, h);
        cs.fill();
        float cy = top - pad;
        for (String row : rows) {
            if (row.isEmpty()) {
                cy -= 6f;
                continue;
            }
            int bar = row.indexOf('|');
            float size = Float.parseFloat(row.substring(0, bar));
            String text = row.substring(bar + 1);
            float[] color = (text.equals("СТОРОНЫ") || text.equals("УСЛОВИЯ")) ? FOREST
                    : (text.equals("Арендодатель") || text.equals("Арендатор") || text.equals("Предмет") ? MUTED : INK);
            text(cs, font, text, size, x + pad, cy, color);
            cy -= 13.5f;
        }
        return top - h;
    }

    static void stamp(PDPageContentStream cs, PDFont font, float x, float top, float w, String role, String name, String when)
            throws Exception {
        float h = 68f;
        cs.setNonStrokingColor(WHITE[0], WHITE[1], WHITE[2]);
        cs.addRect(x, top - h + 4f, w, h);
        cs.fill();
        cs.setStrokingColor(LINE[0], LINE[1], LINE[2]);
        cs.setLineWidth(1f);
        cs.addRect(x, top - h + 4f, w, h);
        cs.stroke();
        text(cs, font, role, 8, x + 12f, top - 14f, FOREST);
        text(cs, font, name, 10, x + 12f, top - 32f, INK);
        text(cs, font, when, 8.5f, x + 12f, top - h + 14f, MUTED);
    }

    static void rule(PDPageContentStream cs, float y, float pageW) throws Exception {
        cs.setStrokingColor(LINE[0], LINE[1], LINE[2]);
        cs.setLineWidth(0.8f);
        cs.moveTo(MARGIN, y);
        cs.lineTo(pageW - MARGIN, y);
        cs.stroke();
    }

    static float block(PDPageContentStream cs, PDFont font, float size, float x, float y, float width, float[] color, List<String> lines)
            throws Exception {
        float cy = y;
        for (String raw : lines) {
            for (String line : wrap(font, size, raw, width)) {
                text(cs, font, line, size, x, cy, color);
                cy -= size + 4f;
            }
            cy -= 2f;
        }
        return cy;
    }

    static void text(PDPageContentStream cs, PDFont font, String s, float size, float x, float y, float[] rgb) throws Exception {
        cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2]);
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(s);
        cs.endText();
    }

    static void boldText(PDPageContentStream cs, PDFont font, String s, float size, float x, float y, float[] rgb) throws Exception {
        cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2]);
        for (float dx : new float[]{0f, 0.28f, 0.55f, 0.82f}) {
            cs.beginText();
            cs.setFont(font, size);
            cs.newLineAtOffset(x + dx, y);
            cs.showText(s);
            cs.endText();
        }
    }

    static List<String> wrap(PDFont font, float size, String text, float maxWidth) throws Exception {
        List<String> lines = new ArrayList<>();
        String[] words = text.split("\\s+");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String trial = cur.length() == 0 ? w : cur + " " + w;
            if (font.getStringWidth(trial) / 1000 * size <= maxWidth) {
                cur.setLength(0);
                cur.append(trial);
            } else {
                if (cur.length() > 0) {
                    lines.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(w);
            }
        }
        if (cur.length() > 0) {
            lines.add(cur.toString());
        }
        return lines.isEmpty() ? List.of("") : lines;
    }

    static void drawAppMark(PDPageContentStream cs, PDFont font, float x, float top, float size) throws Exception {
        float y = top - size;
        float radius = size * 0.22f;
        cs.setNonStrokingColor(MINT[0], MINT[1], MINT[2]);
        fillRoundedRect(cs, x, y, size, size, radius);
        String mark = "N+";
        float markSize = size * 0.48f;
        float markW = font.getStringWidth(mark) / 1000 * markSize;
        float markX = x + (size - markW) / 2f;
        float markY = y + (size - markSize) / 2f + markSize * 0.12f;
        boldText(cs, font, mark, markSize, markX, markY, BLACK);
    }

    static void fillRoundedRect(PDPageContentStream cs, float x, float y, float w, float h, float r) throws Exception {
        float rr = Math.min(r, Math.min(w, h) / 2f);
        float k = 0.5522847498f * rr;
        cs.moveTo(x + rr, y);
        cs.lineTo(x + w - rr, y);
        cs.curveTo(x + w - rr + k, y, x + w, y + rr - k, x + w, y + rr);
        cs.lineTo(x + w, y + h - rr);
        cs.curveTo(x + w, y + h - rr + k, x + w - rr + k, y + h, x + w - rr, y + h);
        cs.lineTo(x + rr, y + h);
        cs.curveTo(x + rr - k, y + h, x, y + h - rr + k, x, y + h - rr);
        cs.lineTo(x, y + rr);
        cs.curveTo(x, y + rr - k, x + rr - k, y, x + rr, y);
        cs.closePath();
        cs.fill();
    }

    static PDFont loadFont(PDDocument doc) throws Exception {
        Path[] files = {
                Path.of("src/main/resources/fonts/NadooActSans.ttf"),
                Path.of("C:\\Windows\\Fonts\\arial.ttf"),
                Path.of("C:\\Windows\\Fonts\\calibri.ttf")
        };
        for (Path p : files) {
            if (Files.exists(p)) {
                try (InputStream in = Files.newInputStream(p)) {
                    return PDType0Font.load(doc, in, true);
                }
            }
        }
        throw new IllegalStateException("No Cyrillic font");
    }
}
