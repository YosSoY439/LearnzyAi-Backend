package th.ac.mju.itsci.learnzy.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

@Service
public class PdfWatermarkUtil {

    private static final float WATERMARK_ALPHA = 0.22f;

    /**
     * Stamps a diagonal and footer ASCII watermark across every page of a PDF using PDFBox 3.0.3.
     * Falls back to original bytes only on malformed PDF exceptions.
     */
    public static byte[] stampWatermark(byte[] pdfBytes, String watermarkLabel) {
        if (pdfBytes == null || pdfBytes.length == 0) {
            return pdfBytes;
        }
        String asciiText = buildWatermarkText(watermarkLabel);
        try (PDDocument document = Loader.loadPDF(pdfBytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDExtendedGraphicsState gs = new PDExtendedGraphicsState();
            gs.setNonStrokingAlphaConstant(WATERMARK_ALPHA);
            gs.setAlphaSourceFlag(true);

            for (PDPage page : document.getPages()) {
                PDRectangle box = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
                float width = box.getWidth();
                float height = box.getHeight();
                float diagX = box.getLowerLeftX() + width * 0.14f;
                float diagY = box.getLowerLeftY() + height * 0.28f;
                float diagFontSize = Math.max(12f, Math.min(22f, width / 28f));

                try (PDPageContentStream cs = new PDPageContentStream(
                        document, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    cs.saveGraphicsState();
                    cs.setGraphicsStateParameters(gs);
                    cs.setNonStrokingColor(0.35f, 0.35f, 0.45f);

                    cs.beginText();
                    cs.setFont(font, diagFontSize);
                    cs.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(35), diagX, diagY));
                    cs.showText(asciiText);
                    cs.endText();

                    cs.beginText();
                    cs.setFont(font, 9f);
                    cs.setTextMatrix(Matrix.getTranslateInstance(box.getLowerLeftX() + 24f, box.getLowerLeftY() + 14f));
                    cs.showText(asciiText);
                    cs.endText();

                    cs.restoreGraphicsState();
                }
            }
            document.save(out);
            return out.toByteArray();
        } catch (IOException malformedPdfEx) {
            return pdfBytes;
        }
    }

    public static String toAsciiLabel(String rawLabel) {
        if (rawLabel == null) {
            return "Licensed Copy";
        }
        String clean = rawLabel.replaceAll("[^\\x20-\\x7E]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.isBlank()) {
            return "Licensed Copy";
        }
        return clean.length() > 60 ? clean.substring(0, 60).trim() : clean;
    }

    static String buildWatermarkText(String watermarkLabel) {
        return "LearnZy Licensed | " + toAsciiLabel(watermarkLabel) + " | DO NOT REDISTRIBUTE";
    }
}
