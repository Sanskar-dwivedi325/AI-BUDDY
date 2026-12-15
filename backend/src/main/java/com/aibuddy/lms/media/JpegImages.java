package com.aibuddy.lms.media;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import org.springframework.web.multipart.MultipartFile;

public final class JpegImages {
    private static final int MAX_PHOTO_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PHOTO_DIMENSION = 4096;

    private JpegImages() {}

    public static byte[] resize(MultipartFile photo, int dimension) {
        return resize(photo, dimension, false);
    }

    public static byte[] signature(MultipartFile photo) {
        return resize(photo, 1600, true);
    }

    private static byte[] resize(MultipartFile photo, int dimension, boolean signature) {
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
                        Math.max(1, (int) Math.round(height * scale)),
                        signature ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    if (signature) graphics.drawImage(source, 0, 0, image.getWidth(), image.getHeight(), null);
                    else graphics.drawImage(source, 0, 0, image.getWidth(), image.getHeight(), Color.WHITE, null);
                } finally {
                    graphics.dispose();
                }
                var output = new ByteArrayOutputStream();
                if (signature) removeSignatureMatte(image, source.getColorModel().hasAlpha());
                if (!ImageIO.write(image, signature ? "PNG" : "JPEG", output)) {
                    throw new IllegalArgumentException("Image encoding failed.");
                }
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalArgumentException("Choose a JPEG or PNG under 2 MB and no larger than 4096 pixels per side.");
        }
    }

    public static void removeSignatureMatte(BufferedImage image, boolean preserveAlpha) {
        int right=image.getWidth()-1;
        int bottom=image.getHeight()-1;
        int[] border={image.getRGB(0,0),image.getRGB(right,0),image.getRGB(0,bottom),image.getRGB(right,bottom),
                image.getRGB(right/2,0),image.getRGB(right/2,bottom),image.getRGB(0,bottom/2),image.getRGB(right,bottom/2)};
        boolean transparent=preserveAlpha && Arrays.stream(border).filter(pixel -> (pixel >>> 24)<240).count()>=2;
        int[] paper=transparent ? null : paperColor(border);
        boolean ink = false;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int pixel = image.getRGB(x,y);
                int alpha = pixel >>> 24;
                int red = (pixel >>> 16) & 255;
                int green = (pixel >>> 8) & 255;
                int blue = pixel & 255;
                if (alpha==0) continue;
                if (paper==null) {
                    ink=true;
                    continue;
                }
                int contrast=Math.max(Math.abs(red-paper[0]),Math.max(Math.abs(green-paper[1]),Math.abs(blue-paper[2])));
                if (contrast<=32) {
                    image.setRGB(x,y,0);
                } else {
                    ink = true;
                    if (contrast<95) {
                        double coverage=(contrast-32)/63.0;
                        image.setRGB(x,y,((int) Math.round(alpha*coverage) << 24)
                                | (unblend(red,paper[0],coverage) << 16) | (unblend(green,paper[1],coverage) << 8)
                                | unblend(blue,paper[2],coverage));
                    }
                }
            }
        }
        if (!ink) throw new IllegalArgumentException("The signature contains no visible ink.");
    }

    private static int[] paperColor(int[] border) {
        int[] paper=new int[3];
        for (int channel=0;channel<3;channel++) {
            int shift=(2-channel)*8;
            paper[channel]=Arrays.stream(border).map(pixel -> (pixel >>> shift) & 255).sorted()
                    .skip(border.length/2).findFirst().orElseThrow();
        }
        if (Arrays.stream(paper).min().orElseThrow()<150 || Arrays.stream(border).filter(pixel ->
                Math.abs(((pixel >>> 16) & 255)-paper[0])<=36 && Math.abs(((pixel >>> 8) & 255)-paper[1])<=36
                && Math.abs((pixel & 255)-paper[2])<=36).count()<5) {
            throw new IllegalArgumentException("The signature does not have a plain light background.");
        }
        return paper;
    }

    private static int unblend(int ink,int paper,double coverage) {
        return Math.clamp(Math.round(paper+(ink-paper)/coverage),0,255);
    }
}
