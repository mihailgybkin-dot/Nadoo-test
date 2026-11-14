package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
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
 * PDF акта приёма-передачи по образцу типового договора аренды Nadoo:
 * шапка оператора, стороны, предмет, стоимость, фото дефектов, подписи ПЭП.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class HandoverActPdfService {

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm");
    private static final float MARGIN = 48f;
    private static final float LEADING = 14f;
    private static final int MAX_PHOTOS = 10;

    private final UploadService uploadService;
    private final DepositPenaltyClaimRepository depositPenaltyClaimRepository;

    public byte[] buildPdf(Deal deal, String itemTitle, User landlord, User tenant) throws IOException {
        return buildPdf(deal, itemTitle, landlord, tenant, false);
    }

    public byte[] buildPdf(Deal deal, String itemTitle, User landlord, User tenant, boolean returnAct) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDFont font = loadFont(doc);
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            float y = page.getMediaBox().getHeight() - MARGIN;
            float width = page.getMediaBox().getWidth() - 2 * MARGIN;
            PDPageContentStream cs = new PDPageContentStream(doc, page);

            y = writeCentered(cs, font, 16, "Nadoo", page, y);
            y -= 6;
            y = writeCentered(cs, font, 14,
                    returnAct ? "АКТ ВОЗВРАТА ИМУЩЕСТВА" : "АКТ ПРИЁМА-ПЕРЕДАЧИ ИМУЩЕСТВА", page, y);
            y = writeCentered(cs, font, 10,
                    returnAct
                            ? "закрывающий акт по итогам аренды (п. 10.5 Типового договора)"
                            : "к Типовому договору аренды между пользователями платформы Nadoo",
                    page, y);
            y -= 8;
            y = writeLines(cs, font, 9, y, width, List.of(
                    "Оператор платформы: ИП Губкин Михаил Александрович",
                    "ИНН 190402023103 · ОГРНИП 321237500415088",
                    "Адрес: РФ, г. Краснодар, ул. 2-я Российская, д. 162, кв. 395",
                    "Email: nadoohelp@mail.ru · https://nadoo.ru"
            ));
            y -= 8;
            y = hline(cs, y, page);
            List<String> headerLines = new ArrayList<>();
            headerLines.add("Сделка № " + shortId(deal) + " от " + fmt(returnAct ? deal.getCompletedAt() : deal.getLandlordHandoverConfirmedAt()));
            headerLines.add("Предмет аренды: " + nz(itemTitle, "Имущество"));
            headerLines.add("Арендодатель: " + fio(landlord));
            headerLines.add("Арендатор: " + fio(tenant));
            headerLines.add(moneyLine("Стоимость периода аренды", deal.getEscrowFirstPeriodRub()));
            headerLines.add(moneyLine("Обеспечительный платёж (залог)", deal.getEscrowDepositRub()));
            headerLines.add(deliveryLine(deal));
            headerLines.add(rentalDurationLine(deal));
            if (returnAct) {
                headerLines.addAll(depositSettlementLines(deal));
            }
            y = writeLines(cs, font, 10, y, width, headerLines);
            y -= 6;
            if (returnAct) {
                y = writeLines(cs, font, 10, y, width, List.of(
                        "1. Арендатор вернул, а Арендодатель принял указанное имущество.",
                        "2. Стороны провели визуальный осмотр при возврате. Загруженные фотографии являются неотъемлемой частью настоящего акта (п. 10.3–10.5 Типового договора аренды).",
                        "3. Подтверждение возврата в приложении Nadoo является подписанием электронного акта простой электронной подписью (ПЭП)."
                ));
            } else {
                y = writeLines(cs, font, 10, y, width, List.of(
                        "1. Арендодатель передал, а Арендатор принял указанное имущество во временное владение и пользование.",
                        "2. Стороны провели визуальный осмотр. Загруженные фотографии являются неотъемлемой частью настоящего акта (п. 5.3–5.5 Типового договора аренды).",
                        "3. Подтверждение передачи в приложении Nadoo является подписанием электронного акта простой электронной подписью (ПЭП)."
                ));
            }

            List<PhotoRef> photos = collectPhotos(deal, returnAct);
            if (photos.isEmpty()) {
                y = writeLines(cs, font, 10, y, width, List.of(
                        returnAct
                                ? "Фото возврата: не приложены. Претензий к состоянию на момент возврата в акте не зафиксировано."
                                : "Фото повреждений / осмотра: не приложены. Претензий к состоянию на момент передачи не заявлено."));
            } else {
                y = writeLines(cs, font, 10, y, width, List.of(
                        returnAct
                                ? ("Фото состояния при возврате (" + photos.size() + "):")
                                : ("Фото состояния и повреждений на момент передачи (" + photos.size() + "):")));
                y -= 4;
                for (PhotoRef photo : photos) {
                    PageCursor space = ensureSpace(doc, page, cs, y, 170);
                    page = space.page;
                    cs = space.cs;
                    y = space.y;
                    y = writeLines(cs, font, 9, y, width, List.of(photo.caption));
                    y = drawImage(cs, doc, photo.image, y, width);
                    y -= 8;
                }
            }

            PageCursor cur = ensureSpace(doc, page, cs, y, 90);
            page = cur.page;
            cs = cur.cs;
            y = cur.y;
            writeLines(cs, font, 10, y, width, List.of(
                    "Подписи сторон (ПЭП в приложении Nadoo, время московское):",
                    returnAct
                            ? ("Арендатор " + fio(tenant) + ": " + fmt(deal.getReturnRequestedAt()) + " (завершение аренды)")
                            : ("Арендодатель " + fio(landlord) + ": " + fmt(deal.getLandlordHandoverConfirmedAt())),
                    returnAct
                            ? ("Арендодатель " + fio(landlord) + ": " + fmt(deal.getCompletedAt()) + " (приём возврата)")
                            : ("Арендатор " + fio(tenant) + ": " + fmt(deal.getTenantReceiptConfirmedAt())),
                    "",
                    "Документ сформирован автоматически платформой Nadoo. Оператор не является стороной договора аренды."
            ));
            cs.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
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
        lines.add("Раздел обеспечительного платежа (залога):");
        lines.add("— всего залог: " + moneyPlain(deposit) + " ₽");
        lines.add("— удержание арендодателю: " + moneyPlain(keep) + " ₽");
        lines.add("— возврат арендатору: " + moneyPlain(tenant) + " ₽");
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            lines.add("— сбор за второй перевод (из остатка арендатора): " + moneyPlain(fee) + " ₽");
        }
        if (keep.compareTo(BigDecimal.ZERO) <= 0) {
            lines.add("Итог: залог возвращён арендатору полностью.");
        } else if (tenant.compareTo(BigDecimal.ZERO) <= 0) {
            lines.add("Итог: залог полностью удержан в пользу арендодателя.");
        } else {
            lines.add("Итог: залог разделён между сторонами.");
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
                            return Files.exists(pathHint(stored)) ? java.util.Optional.of(pathHint(stored)) : java.util.Optional.empty();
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

    private float drawImage(PDPageContentStream cs, PDDocument doc, BufferedImage image, float y, float maxW)
            throws IOException {
        if (image == null) {
            return y;
        }
        PDImageXObject embedded;
        try {
            embedded = JPEGFactory.createFromImage(doc, image, 0.72f);
        } catch (Exception e) {
            embedded = LosslessFactory.createFromImage(doc, image);
        }
        float iw = embedded.getWidth();
        float ih = embedded.getHeight();
        float w = Math.min(maxW, 420f);
        float h = ih * w / iw;
        if (h > 220f) {
            h = 220f;
            w = iw * h / ih;
        }
        cs.drawImage(embedded, MARGIN, y - h, w, h);
        return y - h - 4;
    }

    private static float writeCentered(PDPageContentStream cs, PDFont font, int size, String text, PDPage page, float y)
            throws IOException {
        float tw = font.getStringWidth(text) / 1000 * size;
        float x = (page.getMediaBox().getWidth() - tw) / 2;
        cs.beginText();
        cs.setFont(font, size);
        cs.newLineAtOffset(x, y);
        cs.showText(text);
        cs.endText();
        return y - size - 4;
    }

    private static float writeLines(PDPageContentStream cs, PDFont font, int size,
                                    float y, float width, List<String> lines) throws IOException {
        float cursor = y;
        for (String raw : lines) {
            if (raw == null || raw.isBlank()) {
                cursor -= LEADING / 2;
                continue;
            }
            for (String line : wrap(font, size, raw, width)) {
                cs.beginText();
                cs.setFont(font, size);
                cs.newLineAtOffset(MARGIN, cursor);
                cs.showText(line);
                cs.endText();
                cursor -= LEADING;
            }
        }
        return cursor;
    }

    private record PageCursor(PDPage page, PDPageContentStream cs, float y) {}

    private static PageCursor ensureSpace(PDDocument doc, PDPage page, PDPageContentStream cs, float y, float need)
            throws IOException {
        if (y - need >= MARGIN) {
            return new PageCursor(page, cs, y);
        }
        cs.close();
        PDPage next = new PDPage(PDRectangle.A4);
        doc.addPage(next);
        PDPageContentStream ncs = new PDPageContentStream(doc, next);
        return new PageCursor(next, ncs, next.getMediaBox().getHeight() - MARGIN);
    }

    private static float hline(PDPageContentStream cs, float y, PDPage page) throws IOException {
        cs.moveTo(MARGIN, y);
        cs.lineTo(page.getMediaBox().getWidth() - MARGIN, y);
        cs.stroke();
        return y - 12;
    }

    private static List<String> wrap(PDFont font, int size, String text, float maxWidth) throws IOException {
        List<String> lines = new ArrayList<>();
        String[] words = text.split("\\s+");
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
        String[] resources = { "/fonts/NadooActSans.ttf", "/fonts/DejaVuSans.ttf", "/fonts/LiberationSans-Regular.ttf" };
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
