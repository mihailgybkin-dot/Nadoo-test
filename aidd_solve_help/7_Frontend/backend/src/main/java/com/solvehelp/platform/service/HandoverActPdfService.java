package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.VerificationDocument;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.VerificationDocumentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * PDF акта приёма-передачи / возврата.
 * Современный layout: брендовая полоска, карточки сторон и условий, сетка фото, штампы ПЭП.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HandoverActPdfService {

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");

    private static final float MARGIN = 44f;
    private static final float LEADING = 13.5f;
    private static final int MAX_PHOTOS = 10;

    /** Deep Forest — бренд Nadoo */
    private static final float[] FOREST = {62f / 255f, 132f / 255f, 101f / 255f};
    /** Mint app icon fill */
    private static final float[] MINT = {76f / 255f, 221f / 255f, 198f / 255f};
    private static final float[] INK = {26f / 255f, 31f / 255f, 28f / 255f};
    private static final float[] MUTED = {92f / 255f, 107f / 255f, 99f / 255f};
    private static final float[] LINE = {213f / 255f, 224f / 255f, 218f / 255f};
    private static final float[] CARD = {240f / 255f, 247f / 255f, 244f / 255f};
    private static final float[] WHITE = {1f, 1f, 1f};
    private static final float[] BLACK = {0f, 0f, 0f};

    private final UploadService uploadService;
    private final DepositPenaltyClaimRepository depositPenaltyClaimRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;

    public byte[] buildPdf(Deal deal, String itemTitle, User landlord, User tenant) throws IOException {
        return buildPdf(deal, itemTitle, landlord, tenant, false);
    }

    public byte[] buildPdf(Deal deal, String itemTitle, User landlord, User tenant, boolean returnAct)
            throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFont font = loadFont(doc);
            Ctx ctx = new Ctx(doc, font);
            ctx.newPage();

            drawBrandHeader(ctx);
            drawTitleBlock(ctx, returnAct);
            drawDealChip(ctx, deal, returnAct);
            drawPartiesAndTerms(ctx, deal, itemTitle, landlord, tenant, returnAct);
            drawConfirmBlock(ctx, returnAct);
            drawPhotos(ctx, deal, returnAct);
            drawSignatures(ctx, deal, landlord, tenant, returnAct);
            drawFooter(ctx);

            ctx.cs.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private void drawTopBar(Ctx ctx) throws IOException {
        ctx.cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
        ctx.cs.addRect(0, ctx.pageH - 8f, ctx.pageW, 8f);
        ctx.cs.fill();
        ctx.ink();
        ctx.y = ctx.pageH - MARGIN - 4f;
    }

    private void drawBrandHeader(Ctx ctx) throws IOException {
        float iconSize = 40f;
        float logoTop = ctx.y;
        drawAppMark(ctx, MARGIN, logoTop, iconSize);
        // Лаконичное имя под иконкой: чёрный, жирнее body.
        String word = "Nadoo";
        float wordSize = 14f;
        float wordW = ctx.font.getStringWidth(word) / 1000 * wordSize;
        float wordX = MARGIN + Math.max(0f, (iconSize - wordW) / 2f);
        float wordY = logoTop - iconSize - 14f;
        ctx.cs.setNonStrokingColor(BLACK[0], BLACK[1], BLACK[2]);
        boldTextAt(ctx, word, wordSize, wordX, wordY);
        ctx.ink();
        float metaX = MARGIN + ctx.contentW * 0.48f;
        float metaY = logoTop - 2f;
        metaY = textBlock(ctx, fontSize(9), metaX, metaY, ctx.contentW * 0.52f, MUTED, List.of(
                "Оператор платформы",
                "ИП Губкин Михаил Александрович",
                "ИНН 190402023103 | ОГРНИП 321237500415088",
                "nadoohelp@mail.ru | nadoo.ru"
        ));
        ctx.y = Math.min(wordY - 12f, metaY - 10f);
        thinRule(ctx);
        ctx.y -= 14f;
    }

    /** Векторный app-mark: мятный squircle + N+, без bitmap-обводки. */
    private void drawAppMark(Ctx ctx, float x, float top, float size) throws IOException {
        float y = top - size;
        float radius = size * 0.22f;
        ctx.cs.setNonStrokingColor(MINT[0], MINT[1], MINT[2]);
        fillRoundedRect(ctx.cs, x, y, size, size, radius);
        String mark = "N+";
        float markSize = size * 0.48f;
        float markW = ctx.font.getStringWidth(mark) / 1000 * markSize;
        float markX = x + (size - markW) / 2f;
        float markY = y + (size - markSize) / 2f + markSize * 0.12f;
        ctx.cs.setNonStrokingColor(BLACK[0], BLACK[1], BLACK[2]);
        boldTextAt(ctx, mark, markSize, markX, markY);
    }

    private static void fillRoundedRect(PDPageContentStream cs, float x, float y, float w, float h, float r)
            throws IOException {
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

    private void drawTitleBlock(Ctx ctx, boolean returnAct) throws IOException {
        String title = returnAct ? "Акт возврата имущества" : "Акт приёма-передачи имущества";
        String sub = returnAct
                ? "Закрывающий акт по итогам аренды · п. 10.5 Типового договора"
                : "К Типовому договору аренды между пользователями платформы Nadoo";
        ctx.ink();
        textAt(ctx, title, 16, MARGIN, ctx.y);
        ctx.y -= 18f;
        ctx.muted();
        for (String line : wrap(ctx.font, 9, sub, ctx.contentW)) {
            textAt(ctx, line, 9, MARGIN, ctx.y);
            ctx.y -= 12f;
        }
        ctx.ink();
        ctx.y -= 6f;
    }

    private void drawDealChip(Ctx ctx, Deal deal, boolean returnAct) throws IOException {
        String chip = "Сделка № " + shortId(deal) + "  |  "
                + fmt(returnAct ? deal.getCompletedAt() : deal.getLandlordHandoverConfirmedAt()) + " МСК";
        float padX = 10f;
        float padY = 7f;
        float tw = ctx.font.getStringWidth(chip) / 1000 * 9.5f;
        float boxW = Math.min(ctx.contentW, tw + padX * 2);
        float boxH = 9.5f + padY * 2;
        ctx.ensure(boxH + 12f);
        fillRoundish(ctx, MARGIN, ctx.y - boxH + 4f, boxW, boxH, CARD);
        ctx.cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
        textAt(ctx, chip, 9.5f, MARGIN + padX, ctx.y - padY - 2f);
        ctx.ink();
        ctx.y -= boxH + 14f;
    }

    private void drawPartiesAndTerms(Ctx ctx, Deal deal, String itemTitle, User landlord, User tenant,
                                     boolean returnAct) throws IOException {
        ctx.ensure(150f);
        float gap = 12f;
        float colW = (ctx.contentW - gap) / 2f;
        float leftX = MARGIN;
        float rightX = MARGIN + colW + gap;
        float top = ctx.y;

        List<String> parties = List.of(
                "СТОРОНЫ",
                "Арендодатель",
                fio(landlord),
                passportLine(landlord),
                "",
                "Арендатор",
                fio(tenant),
                passportLine(tenant)
        );
        List<String> terms = new ArrayList<>();
        terms.add("УСЛОВИЯ");
        terms.add("Предмет");
        terms.add(nz(itemTitle, "Имущество"));
        terms.add("");
        terms.add(moneyLine("Период аренды", deal.getEscrowFirstPeriodRub()));
        terms.add(moneyLine("Залог", deal.getEscrowDepositRub()));
        terms.add(deliveryLine(deal));
        terms.add(returnAct ? rentalDurationLine(deal) : rentalStartLine(deal));
        if (returnAct) {
            terms.add("");
            terms.addAll(depositSettlementLines(deal));
        }

        float leftBottom = drawCard(ctx, leftX, top, colW, parties);
        float rightBottom = drawCard(ctx, rightX, top, colW, terms);
        ctx.y = Math.min(leftBottom, rightBottom) - 16f;
    }

    private float drawCard(Ctx ctx, float x, float top, float width, List<String> lines) throws IOException {
        float pad = 12f;
        float innerW = width - pad * 2;
        List<String> wrapped = new ArrayList<>();
        for (String raw : lines) {
            if (raw == null) {
                continue;
            }
            if (raw.isBlank()) {
                wrapped.add("");
                continue;
            }
            boolean label = raw.equals("СТОРОНЫ") || raw.equals("УСЛОВИЯ")
                    || raw.equals("Арендодатель") || raw.equals("Арендатор") || raw.equals("Предмет");
            float size = label && (raw.equals("СТОРОНЫ") || raw.equals("УСЛОВИЯ")) ? 8f
                    : (label ? 8.5f : 10f);
            for (String w : wrap(ctx.font, size, raw, innerW)) {
                wrapped.add(size + "|" + w);
            }
        }
        float bodyH = 0f;
        for (String row : wrapped) {
            if (row.isEmpty()) {
                bodyH += 6f;
            } else {
                bodyH += LEADING;
            }
        }
        float boxH = bodyH + pad * 2;
        fillRoundish(ctx, x, top - boxH + 4f, width, boxH, CARD);
        float cy = top - pad;
        for (String row : wrapped) {
            if (row.isEmpty()) {
                cy -= 6f;
                continue;
            }
            int bar = row.indexOf('|');
            float size = Float.parseFloat(row.substring(0, bar));
            String text = row.substring(bar + 1);
            boolean section = text.equals("СТОРОНЫ") || text.equals("УСЛОВИЯ");
            boolean field = text.equals("Арендодатель") || text.equals("Арендатор") || text.equals("Предмет");
            if (section) {
                ctx.cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
            } else if (field) {
                ctx.muted();
            } else {
                ctx.ink();
            }
            textAt(ctx, text, size, x + pad, cy);
            cy -= LEADING;
        }
        ctx.ink();
        return top - boxH;
    }

    private void drawConfirmBlock(Ctx ctx, boolean returnAct) throws IOException {
        ctx.ensure(90f);
        sectionLabel(ctx, "Что подтвердили стороны");
        List<String> points = returnAct
                ? List.of(
                "1. Арендатор вернул, а Арендодатель принял указанное имущество.",
                "2. Стороны провели визуальный осмотр при возврате. Загруженные фотографии — неотъемлемая часть акта (п. 10.3–10.5 Типового договора аренды).",
                "3. Подтверждение возврата в приложении Nadoo — подписание электронного акта простой электронной подписью (ПЭП).")
                : List.of(
                "1. Арендодатель передал, а Арендатор принял указанное имущество во временное владение и пользование.",
                "2. Стороны провели визуальный осмотр. Загруженные фотографии — неотъемлемая часть акта (п. 5.3–5.5 Типового договора аренды).",
                "3. Подтверждение передачи в приложении Nadoo — подписание электронного акта простой электронной подписью (ПЭП).");
        for (String p : points) {
            for (String line : wrap(ctx.font, 10, p, ctx.contentW)) {
                ctx.ensure(LEADING + 2);
                textAt(ctx, line, 10, MARGIN, ctx.y);
                ctx.y -= LEADING;
            }
            ctx.y -= 3f;
        }
        ctx.y -= 8f;
    }

    private void drawPhotos(Ctx ctx, Deal deal, boolean returnAct) throws IOException {
        List<PhotoRef> photos = collectPhotos(deal, returnAct);
        sectionLabel(ctx, returnAct ? "Фото при возврате" : "Фото при передаче");
        if (photos.isEmpty()) {
            ctx.muted();
            String empty = returnAct
                    ? "Фото не приложены. Претензий к состоянию на момент возврата в акте не зафиксировано."
                    : "Фото не приложены. Претензий к состоянию на момент передачи не заявлено.";
            for (String line : wrap(ctx.font, 10, empty, ctx.contentW)) {
                textAt(ctx, line, 10, MARGIN, ctx.y);
                ctx.y -= LEADING;
            }
            ctx.ink();
            ctx.y -= 10f;
            return;
        }
        ctx.muted();
        textAt(ctx, photos.size() + " кадр(ов) · неотъемлемая часть акта", 9, MARGIN, ctx.y);
        ctx.ink();
        ctx.y -= 14f;

        float gap = 10f;
        float cellW = (ctx.contentW - gap) / 2f;
        for (int i = 0; i < photos.size(); i += 2) {
            PhotoRef a = photos.get(i);
            PhotoRef b = i + 1 < photos.size() ? photos.get(i + 1) : null;
            float need = 168f;
            ctx.ensure(need);
            float top = ctx.y;
            float bottomA = drawPhotoCell(ctx, a, MARGIN, top, cellW);
            float bottomB = b != null ? drawPhotoCell(ctx, b, MARGIN + cellW + gap, top, cellW) : top;
            ctx.y = Math.min(bottomA, bottomB) - 12f;
        }
    }

    private float drawPhotoCell(Ctx ctx, PhotoRef photo, float x, float top, float width) throws IOException {
        ctx.muted();
        textAt(ctx, truncate(photo.caption, 42), 8, x, top);
        ctx.ink();
        float y = top - 12f;
        if (photo.image == null) {
            return y - 4f;
        }
        PDImageXObject embedded;
        try {
            embedded = JPEGFactory.createFromImage(ctx.doc, photo.image, 0.72f);
        } catch (Exception e) {
            try {
                embedded = LosslessFactory.createFromImage(ctx.doc, photo.image);
            } catch (Exception e2) {
                log.warn("Handover act photo embed skipped: {}", e2.getMessage());
                return y - 4f;
            }
        }
        float iw = embedded.getWidth();
        float ih = embedded.getHeight();
        float w = width;
        float h = ih * w / iw;
        if (h > 140f) {
            h = 140f;
            w = iw * h / ih;
        }
        ctx.cs.drawImage(embedded, x, y - h, w, h);
        return y - h - 2f;
    }

    private void drawSignatures(Ctx ctx, Deal deal, User landlord, User tenant, boolean returnAct)
            throws IOException {
        ctx.ensure(110f);
        sectionLabel(ctx, "Подписи сторон · ПЭП");
        float gap = 12f;
        float colW = (ctx.contentW - gap) / 2f;
        String leftTitle = returnAct ? "Арендатор" : "Арендодатель";
        String rightTitle = returnAct ? "Арендодатель" : "Арендатор";
        String leftName = returnAct ? fio(tenant) : fio(landlord);
        String rightName = returnAct ? fio(landlord) : fio(tenant);
        String leftWhen = returnAct
                ? fmt(deal.getReturnRequestedAt()) + " · завершение аренды"
                : fmt(deal.getLandlordHandoverConfirmedAt()) + " · передача";
        String rightWhen = returnAct
                ? fmt(deal.getCompletedAt()) + " · приём возврата"
                : fmt(deal.getTenantReceiptConfirmedAt()) + " · получение";

        float top = ctx.y;
        float leftBottom = drawStamp(ctx, MARGIN, top, colW, leftTitle, leftName, leftWhen);
        float rightBottom = drawStamp(ctx, MARGIN + colW + gap, top, colW, rightTitle, rightName, rightWhen);
        ctx.y = Math.min(leftBottom, rightBottom) - 14f;
    }

    private float drawStamp(Ctx ctx, float x, float top, float width, String role, String name, String when)
            throws IOException {
        float pad = 12f;
        float boxH = 68f;
        fillRoundish(ctx, x, top - boxH + 4f, width, boxH, WHITE);
        ctx.cs.setStrokingColor(LINE[0], LINE[1], LINE[2]);
        ctx.cs.setLineWidth(1f);
        ctx.cs.addRect(x, top - boxH + 4f, width, boxH);
        ctx.cs.stroke();
        ctx.cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
        textAt(ctx, role.toUpperCase(), 8, x + pad, top - 14f);
        ctx.ink();
        float ny = top - 30f;
        for (String line : wrap(ctx.font, 10, name, width - pad * 2)) {
            textAt(ctx, line, 10, x + pad, ny);
            ny -= 12f;
        }
        ctx.muted();
        textAt(ctx, when, 8.5f, x + pad, top - boxH + 14f);
        ctx.ink();
        return top - boxH;
    }

    private void drawFooter(Ctx ctx) throws IOException {
        ctx.ensure(36f);
        thinRule(ctx);
        ctx.y -= 12f;
        ctx.muted();
        for (String line : wrap(ctx.font, 8.5f, "Документ сформирован автоматически платформой Nadoo. "
                + "Оператор не является стороной договора аренды. Время — московское.", ctx.contentW)) {
            textAt(ctx, line, 8.5f, MARGIN, ctx.y);
            ctx.y -= 11f;
        }
        ctx.ink();
    }

    private void sectionLabel(Ctx ctx, String label) throws IOException {
        ctx.ensure(24f);
        ctx.cs.setNonStrokingColor(FOREST[0], FOREST[1], FOREST[2]);
        textAt(ctx, label.toUpperCase(), 8.5f, MARGIN, ctx.y);
        ctx.ink();
        ctx.y -= 14f;
    }

    private void thinRule(Ctx ctx) throws IOException {
        ctx.cs.setStrokingColor(LINE[0], LINE[1], LINE[2]);
        ctx.cs.setLineWidth(0.8f);
        ctx.cs.moveTo(MARGIN, ctx.y);
        ctx.cs.lineTo(ctx.pageW - MARGIN, ctx.y);
        ctx.cs.stroke();
    }

    private static void fillRoundish(Ctx ctx, float x, float y, float w, float h, float[] rgb)
            throws IOException {
        ctx.cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2]);
        ctx.cs.addRect(x, y, w, h);
        ctx.cs.fill();
    }

    private static void textAt(Ctx ctx, String text, float size, float x, float y) throws IOException {
        if (text == null || text.isBlank()) {
            return;
        }
        String safe = fitFont(ctx.font, text);
        if (safe.isBlank()) {
            return;
        }
        ctx.cs.beginText();
        ctx.cs.setFont(ctx.font, size);
        ctx.cs.newLineAtOffset(x, y);
        ctx.cs.showText(safe);
        ctx.cs.endText();
    }

    /** Имитация bold без отдельного TTF (несколько проходов со сдвигом). */
    private static void boldTextAt(Ctx ctx, String text, float size, float x, float y) throws IOException {
        if (text == null || text.isBlank()) {
            return;
        }
        String safe = fitFont(ctx.font, text);
        if (safe.isBlank()) {
            return;
        }
        for (float dx : new float[]{0f, 0.28f, 0.55f, 0.82f}) {
            ctx.cs.beginText();
            ctx.cs.setFont(ctx.font, size);
            ctx.cs.newLineAtOffset(x + dx, y);
            ctx.cs.showText(safe);
            ctx.cs.endText();
        }
    }

    private static float textBlock(Ctx ctx, float size, float x, float y, float width, float[] color,
                                   List<String> lines) throws IOException {
        float cy = y;
        ctx.cs.setNonStrokingColor(color[0], color[1], color[2]);
        for (String raw : lines) {
            for (String line : wrap(ctx.font, size, raw, width)) {
                textAt(ctx, line, size, x, cy);
                cy -= size + 3f;
            }
        }
        return cy;
    }

    private static float fontSize(float v) {
        return v;
    }

    private static String sanitizePdf(String s) {
        return s.replace('\u00A0', ' ')
                .replace("·", "|")
                .replace("—", "-")
                .replace("–", "-")
                .replace("₽", "руб.");
    }

    /** Символы вне TTF не роняют весь акт — иначе письмо уходит без PDF. */
    private static String fitFont(PDFont font, String s) {
        String safe = sanitizePdf(s == null ? "" : s);
        StringBuilder out = new StringBuilder(safe.length());
        for (int i = 0; i < safe.length(); ) {
            int cp = safe.codePointAt(i);
            int n = Character.charCount(cp);
            String ch = safe.substring(i, i + n);
            i += n;
            if (cp == '\n' || cp == '\r' || cp == '\t') {
                out.append(' ');
                continue;
            }
            if (cp < 32) {
                continue;
            }
            try {
                font.encode(ch);
                out.append(ch);
            } catch (Exception ex) {
                out.append(' ');
            }
        }
        return out.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max - 1) + "...";
    }

    private final class Ctx {
        final PDDocument doc;
        final PDFont font;
        PDPage page;
        PDPageContentStream cs;
        float y;
        float pageW;
        float pageH;
        float contentW;

        Ctx(PDDocument doc, PDFont font) {
            this.doc = doc;
            this.font = font;
        }

        void newPage() throws IOException {
            if (cs != null) {
                cs.close();
            }
            page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            cs = new PDPageContentStream(doc, page);
            pageW = page.getMediaBox().getWidth();
            pageH = page.getMediaBox().getHeight();
            contentW = pageW - 2 * MARGIN;
            y = pageH - MARGIN;
            drawTopBar(this);
            y = pageH - MARGIN - 10f;
        }

        void ensure(float need) throws IOException {
            if (y - need < MARGIN + 20f) {
                newPage();
            }
        }

        void ink() throws IOException {
            cs.setNonStrokingColor(INK[0], INK[1], INK[2]);
        }

        void muted() throws IOException {
            cs.setNonStrokingColor(MUTED[0], MUTED[1], MUTED[2]);
        }
    }

    private List<PhotoRef> collectPhotos(Deal deal, boolean returnAct) {
        List<PhotoRef> out = new ArrayList<>();
        if (returnAct) {
            addPhotos(out, deal.getReturnPhotoUrls(), "Возврат — фото арендатора");
            addPhotos(out, deal.getLandlordReturnPhotoUrls(), "Возврат — фото арендодателя");
            DepositPenaltyClaim claim = latestSettledClaim(deal);
            if (claim != null) {
                addPhotos(out, claim.getEvidenceUrls(), "Доказательства по разделу залога");
            }
        } else {
            addPhotos(out, deal.getInspectionPhotoUrls(), "Осмотр / повреждения (арендатор)");
            addPhotos(out, deal.getTenantHandoverPhotoUrls(), "Фото передачи (арендатор)");
            addPhotos(out, deal.getPickupPhotoUrls(), "Фото передачи (арендодатель)");
        }
        return out;
    }

    private List<String> depositSettlementLines(Deal deal) {
        BigDecimal deposit = deal.getEscrowDepositRub();
        if (deposit == null || deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return List.of();
        }
        String method = deal.getDepositMethod() == null ? "" : deal.getDepositMethod().trim().toLowerCase();
        if ("cash".equals(method) || "none".equals(method)) {
            return List.of(
                    "Раздел залога: наличными / вне резерва Nadoo — взаиморасчёт сторон вне платформы.");
        }
        DepositPenaltyClaim claim = latestSettledClaim(deal);
        BigDecimal keep = BigDecimal.ZERO.setScale(2);
        BigDecimal fee = BigDecimal.ZERO.setScale(2);
        if (claim != null) {
            if (claim.getApprovedAmountRub() != null) {
                keep = claim.getApprovedAmountRub().setScale(2, java.math.RoundingMode.HALF_UP);
            } else if (claim.getClaimedAmountRub() != null) {
                keep = claim.getClaimedAmountRub().setScale(2, java.math.RoundingMode.HALF_UP);
            }
            if (claim.getTransferFeeRub() != null) {
                fee = claim.getTransferFeeRub().setScale(2, java.math.RoundingMode.HALF_UP);
            }
        }
        if (keep.compareTo(deposit) > 0) {
            keep = deposit;
        }
        BigDecimal tenant = deposit.subtract(keep).subtract(fee).max(BigDecimal.ZERO)
                .setScale(2, java.math.RoundingMode.HALF_UP);
        List<String> lines = new ArrayList<>();
        lines.add("Раздел залога");
        lines.add("Всего: " + moneyPlain(deposit) + " ₽");
        lines.add("Удержание арендодателю: " + moneyPlain(keep) + " ₽");
        lines.add("Возврат арендатору: " + moneyPlain(tenant) + " ₽");
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            lines.add("Сбор за второй перевод: " + moneyPlain(fee) + " ₽");
        }
        if (keep.compareTo(BigDecimal.ZERO) <= 0) {
            lines.add("Итог: залог возвращён полностью.");
        } else if (tenant.compareTo(BigDecimal.ZERO) <= 0) {
            lines.add("Итог: залог удержан полностью.");
        } else {
            lines.add("Итог: залог разделён.");
        }
        return lines;
    }

    private DepositPenaltyClaim latestSettledClaim(Deal deal) {
        if (deal == null || deal.getId() == null || depositPenaltyClaimRepository == null) {
            return null;
        }
        return depositPenaltyClaimRepository
                .findFirstByDealIdAndStatusInOrderByCreatedAtDesc(
                        deal.getId(), List.of("accepted", "resolved"))
                .orElse(null);
    }

    private static String moneyPlain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
    }

    private void addPhotos(List<PhotoRef> out, List<String> urls, String caption) {
        if (urls == null) {
            return;
        }
        int i = 0;
        for (String url : urls) {
            if (out.size() >= MAX_PHOTOS) {
                return;
            }
            i++;
            BufferedImage img = loadImage(url);
            if (img != null) {
                out.add(new PhotoRef(caption + " — фото " + i, img));
            }
        }
    }

    private BufferedImage loadImage(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = readBytes(url.trim());
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            BufferedImage raw = ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            if (raw == null) {
                return null;
            }
            BufferedImage scaled = scale(raw, 720);
            if (scaled.getType() != BufferedImage.TYPE_INT_RGB) {
                BufferedImage rgb = new BufferedImage(scaled.getWidth(), scaled.getHeight(), BufferedImage.TYPE_INT_RGB);
                Graphics2D g = rgb.createGraphics();
                g.drawImage(scaled, 0, 0, java.awt.Color.WHITE, null);
                g.dispose();
                return rgb;
            }
            return scaled;
        } catch (Exception e) {
            log.warn("Handover act photo skipped: {}", e.getMessage());
            return null;
        }
    }

    private byte[] readBytes(String url) throws IOException {
        if (url.startsWith("data:image/")) {
            int comma = url.indexOf(',');
            if (comma < 0) {
                return null;
            }
            return Base64.getDecoder().decode(url.substring(comma + 1));
        }
        String stored = storedName(url);
        if (stored != null) {
            return uploadService.resolvePublicImage(stored)
                    .or(() -> {
                        try {
                            return Files.exists(pathHint(stored))
                                    ? java.util.Optional.of(pathHint(stored))
                                    : java.util.Optional.empty();
                        } catch (Exception e) {
                            return java.util.Optional.empty();
                        }
                    })
                    .filter(Files::exists)
                    .map(p -> {
                        try {
                            return Files.readAllBytes(p);
                        } catch (IOException e) {
                            return null;
                        }
                    })
                    .orElse(null);
        }
        return null;
    }

    private static Path pathHint(String storedName) {
        return Paths.get("uploads", storedName);
    }

    private static String storedName(String url) {
        int i = url.indexOf("/v1/uploads/");
        if (i >= 0) {
            String rest = url.substring(i + "/v1/uploads/".length());
            int q = rest.indexOf('?');
            return q >= 0 ? rest.substring(0, q) : rest;
        }
        int j = url.indexOf("/uploads/");
        if (j >= 0) {
            String rest = url.substring(j + "/uploads/".length());
            int q = rest.indexOf('?');
            String name = q >= 0 ? rest.substring(0, q) : rest;
            int slash = name.lastIndexOf('/');
            return slash >= 0 ? name.substring(slash + 1) : name;
        }
        return null;
    }

    private static BufferedImage scale(BufferedImage src, int maxW) {
        if (src.getWidth() <= maxW) {
            return src;
        }
        int w = maxW;
        int h = Math.max(1, src.getHeight() * w / src.getWidth());
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    private static List<String> wrap(PDFont font, float size, String text, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        if (text == null) {
            return lines;
        }
        String safe = fitFont(font, text);
        String[] words = safe.split("\\s+");
        StringBuilder cur = new StringBuilder();
        for (String w : words) {
            String trial = cur.isEmpty() ? w : cur + " " + w;
            float tw = font.getStringWidth(trial) / 1000 * size;
            if (tw <= maxWidth) {
                cur.setLength(0);
                cur.append(trial);
            } else {
                if (!cur.isEmpty()) {
                    lines.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(w);
            }
        }
        if (!cur.isEmpty()) {
            lines.add(cur.toString());
        }
        return lines.isEmpty() ? List.of("") : lines;
    }

    private static PDFont loadFont(PDDocument doc) throws IOException {
        String[] resources = {"/fonts/NadooActSans.ttf", "/fonts/DejaVuSans.ttf", "/fonts/LiberationSans-Regular.ttf"};
        for (String res : resources) {
            try (InputStream in = HandoverActPdfService.class.getResourceAsStream(res)) {
                if (in != null) {
                    return PDType0Font.load(doc, in, true);
                }
            }
        }
        Path[] files = {
                Paths.get("/usr/share/fonts/dejavu/DejaVuSans.ttf"),
                Paths.get("/usr/share/fonts/ttf-dejavu/DejaVuSans.ttf"),
                Paths.get("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
                Paths.get("/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf"),
                Paths.get("C:\\Windows\\Fonts\\arial.ttf"),
                Paths.get("C:\\Windows\\Fonts\\calibri.ttf")
        };
        for (Path p : files) {
            if (Files.exists(p)) {
                try (InputStream in = Files.newInputStream(p)) {
                    return PDType0Font.load(doc, in, true);
                }
            }
        }
        throw new IOException("Cyrillic TTF not found for handover act PDF");
    }

    private static String fio(User u) {
        if (u == null) {
            return "Не указано";
        }
        String ln = u.getLastName() != null ? u.getLastName().trim() : "";
        String fn = u.getFirstName() != null ? u.getFirstName().trim() : "";
        String mn = u.getMiddleName() != null ? u.getMiddleName().trim() : "";
        String full = (ln + " " + fn + " " + mn).trim().replaceAll("\\s+", " ");
        return full.isEmpty() ? "Не указано" : full;
    }

    private String passportLine(User u) {
        if (u == null || u.getId() == null) {
            return "Паспорт: —";
        }
        return verificationDocumentRepository.findByUserIdOrderByCreatedAtDesc(u.getId()).stream()
                .filter(doc -> "verified".equalsIgnoreCase(doc.getStatus()))
                .findFirst()
                .map(HandoverActPdfService::formatPassport)
                .orElse("Паспорт: —");
    }

    private static String formatPassport(VerificationDocument doc) {
        String series = doc.getPassportSeries() != null ? doc.getPassportSeries().trim() : "";
        String number = doc.getPassportNumber() != null ? doc.getPassportNumber().trim() : "";
        if (series.isEmpty() && number.isEmpty()) {
            return "Паспорт: —";
        }
        if (series.isEmpty()) {
            return "Паспорт: " + number;
        }
        if (number.isEmpty()) {
            return "Паспорт: " + series;
        }
        return "Паспорт: " + series + " " + number;
    }

    private static String fmt(Instant t) {
        return t != null ? FMT.format(t.atZone(MOSCOW)) : "—";
    }

    private static String shortId(Deal deal) {
        String id = deal.getId() != null ? deal.getId().toString() : "";
        return id.length() >= 8 ? id.substring(0, 8).toUpperCase() : id;
    }

    private static String nz(String s, String fallback) {
        return s == null || s.isBlank() ? fallback : s.trim();
    }

    private static String moneyLine(String label, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return label + ": —";
        }
        return label + ": " + amount.stripTrailingZeros().toPlainString() + " ₽";
    }

    private static String deliveryLine(Deal deal) {
        BigDecimal del = deal.getDeliveryFeeRub();
        if (del == null || del.compareTo(BigDecimal.ZERO) <= 0) {
            return "Способ получения: самовывоз";
        }
        return "Доставка: " + del.stripTrailingZeros().toPlainString() + " ₽";
    }

    private static String rentalStartLine(Deal deal) {
        Instant start = deal.getTenantReceiptConfirmedAt();
        if (start == null) {
            start = deal.getLandlordHandoverConfirmedAt();
        }
        if (start == null) {
            start = Instant.now();
        }
        return "Время начала аренды: " + FMT.format(start.atZone(MOSCOW)) + " (МСК)";
    }

    private static String rentalDurationLine(Deal deal) {
        Instant start = deal.getTenantReceiptConfirmedAt();
        if (start == null) {
            start = deal.getLandlordHandoverConfirmedAt();
        }
        Instant end = deal.getCompletedAt() != null ? deal.getCompletedAt() : Instant.now();
        if (start == null || end.isBefore(start)) {
            return "Фактический срок аренды: —";
        }
        long minutes = java.time.Duration.between(start, end).toMinutes();
        long hours = minutes / 60;
        long mins = minutes % 60;
        return "Фактический срок аренды: " + hours + " ч " + mins + " мин";
    }

    private record PhotoRef(String caption, BufferedImage image) {}
}
