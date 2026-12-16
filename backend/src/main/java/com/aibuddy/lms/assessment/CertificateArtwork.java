package com.aibuddy.lms.assessment;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import com.aibuddy.lms.IndiaTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import javax.imageio.ImageIO;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.ContentStreamWriter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.media.JpegImages;

final class CertificateArtwork {
    private static final float WIDTH = 792;
    private static final float HEIGHT = 612;
    private static final float CENTER = WIDTH / 2;
    private static final Color BURGUNDY = Color.decode("#81143B");
    private static final Color INK = Color.decode("#341B2A");
    private static final Color MUTED = Color.decode("#694555");
    private static final Color BORDER = Color.decode("#BB7F96");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH)
            .withZone(IndiaTime.ZONE);

    private CertificateArtwork() {}

    static byte[] upgrade(byte[] pdf, String verificationUrl) {
        try (var document = Loader.loadPDF(pdf); var bytes = new ByteArrayOutputStream()) {
            if (document.getNumberOfPages() != 1) throw new IOException("Unexpected certificate page count.");
            var page = document.getPage(0);
            var parser = new PDFStreamParser(page);
            try {
                var tokens = parser.parse().stream().map(token ->
                        token instanceof COSString text && text.getString().startsWith("Verification ID: ")
                                ? new COSString("") : token).toList();
                var content = new PDStream(document);
                try (var output = content.createOutputStream(COSName.FLATE_DECODE)) {
                    new ContentStreamWriter(output).writeTokens(tokens);
                }
                page.setContents(content);
            } finally {
                parser.close();
            }
            byte[] signature = legacySignature(pdf);
            if (signature != null) {
                var resources = page.getResources();
                var name = resources.getXObjectNames().iterator().next();
                resources.put(name, PDImageXObject.createFromByteArray(document, signature, "Teacher signature"));
            }
            try (var stream = new PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                drawLogo(document, stream);
                verificationQr(page, stream, verificationUrl);
            }
            document.save(bytes);
            return bytes.toByteArray();
        } catch (IOException | IllegalArgumentException | com.google.zxing.WriterException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"The issued certificate could not be updated.");
        }
    }

    static byte[] legacySignature(byte[] pdf) {
        try (var document = Loader.loadPDF(pdf); var output = new ByteArrayOutputStream()) {
            if (document.getNumberOfPages()!=1) return null;
            var resources=document.getPage(0).getResources();
            if (resources==null) return null;
            var objects=resources.getXObjectNames().iterator();
            if (!objects.hasNext()) return null;
            var name=objects.next();
            if (objects.hasNext() || !(resources.getXObject(name) instanceof PDImageXObject signature)
                    || Math.max(signature.getWidth(),signature.getHeight())>1600) {
                throw new IOException("Unexpected legacy certificate artwork.");
            }
            var source=signature.getImage();
            boolean whiteMatte=nearlyWhite(source.getRGB(0,0))
                    && nearlyWhite(source.getRGB(source.getWidth()-1,source.getHeight()-1));
            var image=new BufferedImage(source.getWidth(),source.getHeight(),BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0,0,image.getWidth(),image.getHeight(),
                    source.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()),0,image.getWidth());
            if (whiteMatte && signature.getSoftMask() == null) {
                try {
                    JpegImages.removeSignatureMatte(image,false);
                } catch (IllegalArgumentException invalidMatte) {
                    // Retain the exact legacy image when its background cannot be safely removed.
                    image.setRGB(0,0,image.getWidth(),image.getHeight(),
                            source.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()),0,image.getWidth());
                }
            }
            ImageIO.write(image, "PNG", output);
            return output.toByteArray();
        } catch (IOException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"The issued certificate PDF could not be opened.");
        }
    }

    private static boolean nearlyWhite(int pixel) {
        return ((pixel >>> 16) & 255)>=247 && ((pixel >>> 8) & 255)>=247 && (pixel & 255)>=247;
    }

    static byte[] render(String student, String course, String verificationUrl, Instant issuedAt, String font, byte[] signature) {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(WIDTH, HEIGHT));
            document.addPage(page);
            PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDFont names = bold;
            if (!font.isBlank()) {
                try (var file = Files.newInputStream(Path.of(font))) {
                    names = PDType0Font.load(document, file);
                }
            }
            try (var stream = new PDPageContentStream(document, page)) {
                background(stream);
                centered(stream, bold, 80, 201, 555, 390, Color.decode("#F1DEE6"), "AI Buddy", false);
                drawLogo(document, stream);
                rule(stream, 352, 490, 440, 490, BURGUNDY, 1.5f);
                centered(stream, bold, 35, 439, CENTER, 650, INK, "Certificate of Completion", false);
                centered(stream, regular, 13, 399, CENTER, 580, MUTED, "Presented to", false);
                centered(stream, names, 45, 339, CENTER, 630, BURGUNDY, student, names != bold);
                centered(stream, regular, 14, 296, CENTER, 600, MUTED, "for successfully completing", false);
                centered(stream, names, 28, 251, CENTER, 630, INK, course, names != bold);

                if (signature != null) {
                    var image = PDImageXObject.createFromByteArray(document, signature, "Teacher signature");
                    float scale = Math.min(204f / image.getWidth(), 69f / image.getHeight());
                    float width = scale * image.getWidth();
                    stream.drawImage(image, 224 - width / 2, 144, width, scale * image.getHeight());
                }
                rule(stream, 116, 139, 332, 139, BURGUNDY, .9f);
                centered(stream, bold, 11, 117, 224, 216, INK, "Teacher signature", false);
                rule(stream, 460, 139, 676, 139, BORDER, .9f);
                centered(stream, bold, 15, 151, 568, 216, INK, DATE.format(issuedAt), false);
                centered(stream, regular, 11, 117, 568, 216, MUTED, "Date issued", false);
                verificationQr(page, stream, verificationUrl);
            }
            document.save(output);
            return output.toByteArray();
        } catch (IOException | IllegalArgumentException | com.google.zxing.WriterException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The certificate could not be rendered. Check the configured certificate font.");
        }
    }

    private static void drawLogo(PDDocument document, PDPageContentStream stream) throws IOException {
        try (var logo = CertificateArtwork.class.getResourceAsStream("/certificate-logo.png")) {
            if (logo == null) throw new IOException("Certificate logo is unavailable.");
            var artwork = PDImageXObject.createFromByteArray(document, logo.readAllBytes(), "AI Buddy logo");
            float width = 114;
            stream.drawImage(artwork, 722 - width, 511, width, width * artwork.getHeight() / artwork.getWidth());
        }
    }

    private static void verificationQr(PDPage page, PDPageContentStream stream, String url)
            throws IOException, com.google.zxing.WriterException {
        float x = 48, y = 44, size = 70;
        var matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 1, 1,
                java.util.Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 4));
        float module = size / matrix.getWidth();
        stream.setNonStrokingColor(Color.WHITE);
        stream.addRect(x, y, size, size);
        stream.fill();
        stream.setNonStrokingColor(Color.BLACK);
        for (int row = 0; row < matrix.getHeight(); row++) {
            for (int column = 0; column < matrix.getWidth(); column++) {
                if (matrix.get(column, row)) {
                    stream.addRect(x + column * module, y + (matrix.getHeight() - row - 1) * module, module, module);
                }
            }
        }
        stream.fill();
        var action = new PDActionURI();
        action.setURI(url);
        var link = new PDAnnotationLink();
        link.setRectangle(new PDRectangle(x, y, size, size));
        link.setAction(action);
        page.getAnnotations().add(link);
    }

    private static void background(PDPageContentStream stream) throws IOException {
        stream.setNonStrokingColor(Color.decode("#EED3DF"));
        stream.addRect(0, 0, WIDTH, HEIGHT);
        stream.fill();
        stream.setNonStrokingColor(Color.decode("#FFF7F5"));
        stream.addRect(28, 28, WIDTH - 56, HEIGHT - 56);
        stream.fill();
        stream.setNonStrokingColor(Color.decode("#F8E8EE"));
        stream.moveTo(533, 28);
        stream.lineTo(WIDTH - 28, 28);
        stream.lineTo(WIDTH - 28, HEIGHT - 28);
        stream.lineTo(686, HEIGHT - 28);
        stream.closePath();
        stream.fill();
        stream.setStrokingColor(BURGUNDY);
        stream.setLineWidth(2);
        stream.addRect(26, 26, WIDTH - 52, HEIGHT - 52);
        stream.stroke();
        stream.setStrokingColor(BORDER);
        stream.setLineWidth(.65f);
        stream.addRect(34, 34, WIDTH - 68, HEIGHT - 68);
        stream.stroke();
        rule(stream, 64, 554, 106, 554, BURGUNDY, 2);
        rule(stream, 64, 554, 64, 512, BURGUNDY, 2);
        rule(stream, 686, 58, 728, 58, BURGUNDY, 2);
        rule(stream, 728, 58, 728, 100, BURGUNDY, 2);
    }

    private static void rule(PDPageContentStream stream, float x1, float y1, float x2, float y2,
                             Color color, float weight) throws IOException {
        stream.setStrokingColor(color);
        stream.setLineWidth(weight);
        stream.moveTo(x1, y1);
        stream.lineTo(x2, y2);
        stream.stroke();
    }

    private static void centered(PDPageContentStream stream, PDFont font, float size, float baseline,
                                 float center, float maxWidth, Color color, String value, boolean emphasize)
            throws IOException {
        String text = value.replaceAll("[\\p{Cntrl}]", " ");
        float unitWidth = font.getStringWidth(text) / 1000;
        float actualSize = unitWidth * size > maxWidth ? maxWidth / unitWidth : size;
        stream.saveGraphicsState();
        stream.setNonStrokingColor(color);
        if (emphasize) {
            stream.setStrokingColor(color);
            stream.setLineWidth(.5f);
        }
        stream.beginText();
        if (emphasize) stream.setRenderingMode(RenderingMode.FILL_STROKE);
        stream.setFont(font, actualSize);
        stream.newLineAtOffset(center - unitWidth * actualSize / 2, baseline);
        stream.showText(text);
        stream.endText();
        stream.restoreGraphicsState();
    }
}
