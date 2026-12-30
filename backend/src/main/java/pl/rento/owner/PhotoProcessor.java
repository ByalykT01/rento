package pl.rento.owner;

import java.awt.Color;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Semaphore;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.drew.imaging.jpeg.JpegProcessingException;
import com.drew.imaging.jpeg.JpegSegmentReader;
import com.drew.imaging.jpeg.JpegSegmentType;
import com.drew.lang.ByteArrayReader;
import com.drew.lang.StreamReader;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifIFD0Directory;
import com.drew.metadata.exif.ExifReader;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Component
class PhotoProcessor {
    private static final int MAX_UPLOAD_BYTES = 8 * 1024 * 1024;
    private static final int MAX_STORED_BYTES = 1024 * 1024;
    private static final int MAX_PIXELS = 20_000_000;
    private static final int MAX_EDGE = 1600;
    private static final int THUMBNAIL_EDGE = 256;
    private static final int PNG_ANIMATION_CONTROL = 0x6163544c;
    private static final int PNG_EXIF = 0x65584966;
    private static final int PNG_END = 0x49454e44;

    private final Semaphore slots = new Semaphore(2);

    Processed process(MultipartFile file) {
        if (file.getSize() > MAX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "Photos must be at most 8 MiB");
        }
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Photo processing is busy. Try again.");
        }
        try {
            byte[] source = file.getBytes();
            try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(source))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw unsupported();
                var reader = readers.next();
                try {
                    String format = reader.getFormatName();
                    if (!"JPEG".equalsIgnoreCase(format) && !"PNG".equalsIgnoreCase(format)) throw unsupported();
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                        throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE,
                                "Photos must be at most 20 megapixels");
                    }
                    int orientation = "PNG".equalsIgnoreCase(format) ? pngOrientation(source) : jpegOrientation(source);
                    return resizeAndEncode(reader.read(0), orientation, sha256(source));
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException | JpegProcessingException | IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "The photo could not be processed", e);
        } finally {
            slots.release();
        }
    }

    private static ResponseStatusException unsupported() {
        return new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Choose a JPEG or PNG photo");
    }

    private static int jpegOrientation(byte[] source) throws IOException, JpegProcessingException {
        var segments = JpegSegmentReader.readSegments(new StreamReader(new ByteArrayInputStream(source)),
                List.of(JpegSegmentType.APP1));
        var metadata = new Metadata();
        new ExifReader().readJpegSegments(segments.getSegments(JpegSegmentType.APP1), metadata, JpegSegmentType.APP1);
        return orientation(metadata);
    }

    private static int pngOrientation(byte[] source) throws IOException {
        var chunks = ByteBuffer.wrap(source).position(8);
        var metadata = new Metadata();
        while (chunks.remaining() >= 12) {
            int length = chunks.getInt();
            int type = chunks.getInt();
            if (length < 0 || length > chunks.remaining() - 4) break;
            if (type == PNG_ANIMATION_CONTROL) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, "Animated PNGs are unavailable");
            }
            if (type == PNG_END && length == 0) return orientation(metadata);
            if (type == PNG_EXIF) {
                if (length > 65_535) throw new IOException("PNG EXIF chunk exceeds the metadata size limit");
                new ExifReader().extract(new ByteArrayReader(Arrays.copyOfRange(source, chunks.position(), chunks.position() + length)), metadata);
            }
            chunks.position(chunks.position() + length + 4);
        }
        throw new IOException("Incomplete PNG");
    }

    private static int orientation(Metadata metadata) {
        var exif = metadata.getFirstDirectoryOfType(ExifIFD0Directory.class);
        Integer value = exif == null ? null : exif.getInteger(ExifIFD0Directory.TAG_ORIENTATION);
        return value == null ? 1 : value;
    }

    private static Processed resizeAndEncode(BufferedImage source, int orientation, byte[] digest) throws IOException {
        var resized = resized(source, orientation, MAX_EDGE);
        byte[] jpeg = encode(resized, 0.84f);
        if (jpeg.length > MAX_STORED_BYTES) {
            resized = resized(source, orientation, MAX_EDGE / 2);
            jpeg = encode(resized, 0.75f);
            if (jpeg.length > MAX_STORED_BYTES) throw new IOException("Processed photo exceeds 1 MiB");
        }
        // The intermediate image already has its orientation applied.
        byte[] thumbnail = Math.max(resized.getWidth(), resized.getHeight()) > THUMBNAIL_EDGE
                ? encode(resized(resized, 1, THUMBNAIL_EDGE), 0.75f) : null;
        return new Processed(jpeg, resized.getWidth(), resized.getHeight(), digest, thumbnail);
    }

    private static BufferedImage resized(BufferedImage source, int orientation, int maxEdge) {
        int width = source.getWidth();
        int height = source.getHeight();
        boolean rotated = orientation >= 5 && orientation <= 8;
        int orientedWidth = rotated ? height : width;
        int orientedHeight = rotated ? width : height;
        double scale = Math.min(1, (double) maxEdge / Math.max(width, height));
        int finalWidth = Math.max(1, (int) Math.round(orientedWidth * scale));
        int finalHeight = Math.max(1, (int) Math.round(orientedHeight * scale));
        var target = new BufferedImage(finalWidth, finalHeight, BufferedImage.TYPE_INT_RGB);
        var graphics = target.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, finalWidth, finalHeight);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.scale((double) finalWidth / orientedWidth, (double) finalHeight / orientedHeight);
            graphics.drawImage(source, orientationTransform(orientation, width, height), null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static AffineTransform orientationTransform(int orientation, int width, int height) {
        return switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
            case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
            default -> new AffineTransform();
        };
    }

    private static byte[] encode(BufferedImage image, float quality) throws IOException {
        var buffer = new ByteArrayOutputStream();
        var writer = ImageIO.getImageWritersByFormatName("JPEG").next();
        try (var output = new MemoryCacheImageOutputStream(buffer)) {
            writer.setOutput(output);
            var parameters = writer.getDefaultWriteParam();
            parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            parameters.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), parameters);
        } finally {
            writer.dispose();
        }
        return buffer.toByteArray();
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    record Processed(byte[] jpeg, int width, int height, byte[] digest, byte[] thumbnail) {}
}
