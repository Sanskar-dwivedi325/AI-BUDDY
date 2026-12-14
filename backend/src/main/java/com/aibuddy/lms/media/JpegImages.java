package com.aibuddy.lms.media;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.web.multipart.MultipartFile;

public final class JpegImages {
    private static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PHOTO_DIMENSION = 4096;

    private JpegImages() {}

    public static byte[] resize(MultipartFile photo, int dimension) {
        if (photo.getSize() > MAX_PHOTO_BYTES) throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
        try (var input = photo.getInputStream(); var stream = new MemoryCacheImageInputStream(input)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
            var reader = readers.next();
            try {
                var format = reader.getFormatName();
                if (!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || Math.max(width, height) > MAX_PHOTO_DIMENSION) throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
                int subsample = Math.max(1, Math.max(width, height) / (dimension * 2));
                var parameters = reader.getDefaultReadParam();
                parameters.setSourceSubsampling(subsample, subsample, 0, 0);
                var source = reader.read(0, parameters);
                double scale = Math.min(1.0, (double) dimension / Math.max(width, height));
                var image = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)), BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(source, 0, 0, image.getWidth(), image.getHeight(), Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(image, "JPEG", output)) throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
        }
    }

}
