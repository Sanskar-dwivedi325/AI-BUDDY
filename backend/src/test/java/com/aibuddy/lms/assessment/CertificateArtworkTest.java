package com.aibuddy.lms.assessment;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import javax.imageio.ImageIO;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CertificateArtworkTest {
    @Test
    void keepsLegacySignatureInkAndRendersAScannableQrWithoutPrintedId() throws Exception {
        var originalImage = new BufferedImage(240, 80, BufferedImage.TYPE_INT_RGB);
        var graphics = originalImage.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, 240, 80);
            graphics.setColor(Color.BLACK);
            graphics.fillRect(86, 30, 34, 8);
        } finally {
            graphics.dispose();
        }
        byte[] legacy;
        try (var pdf = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(792, 612));
            pdf.addPage(page);
            try (var stream = new PDPageContentStream(pdf, page)) {
                stream.drawImage(JPEGFactory.createFromImage(pdf, originalImage), 0, 0);
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 11);
                stream.newLineAtOffset(240, 339);
                stream.showText("Original Learner");
                stream.newLineAtOffset(0, -272);
                stream.showText("Verification ID: retired-fixture");
                stream.endText();
            }
            pdf.save(bytes);
            legacy = bytes.toByteArray();
        }
        byte[] signature = CertificateArtwork.legacySignature(legacy);
        var transparent = ImageIO.read(new ByteArrayInputStream(signature));
        assertThat(transparent.getRGB(0, 0) >>> 24).isZero();
        assertThat(transparent.getRGB(100, 34) >>> 24).isEqualTo(255);

        String url = "https://lms.example.invalid/certificates/verify?id=61770342-70fc-486c-b854-6511bcfe60ab";
        try (var updated = Loader.loadPDF(CertificateArtwork.upgrade(legacy, url))) {
            assertThat(new PDFTextStripper().getText(updated)).contains("Original Learner")
                    .doesNotContain("Verification ID", "retired-fixture");
        }
        try (var document = Loader.loadPDF(CertificateArtwork.render("Example Learner", "Database Systems", url,
                Instant.EPOCH, "", signature))) {
            assertThat(new PDFTextStripper().getText(document))
                    .contains("Example Learner", "Database Systems").doesNotContain("Verification ID", "61770342");
            var link = (PDAnnotationLink) document.getPage(0).getAnnotations().getFirst();
            assertThat(((PDActionURI) link.getAction()).getURI()).isEqualTo(url);
            var full = new PDFRenderer(document).renderImage(0, 3);
            var qr = full.getSubimage(144, (612 - 114) * 3, 210, 210);
            var pixels = qr.getRGB(0, 0, 210, 210, null, 0, 210);
            var decoded = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(
                    new RGBLuminanceSource(210, 210, pixels))));
            assertThat(decoded.getText()).isEqualTo(url);
        }
    }
}
