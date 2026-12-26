package com.todobom.opennotescanner;

import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.shapes.PathShape;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.FormatException;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.todobom.opennotescanner.helpers.DocumentEnhanceEngine;
import com.todobom.opennotescanner.helpers.OpenNoteMessage;
import com.todobom.opennotescanner.helpers.PreviewFrame;
import com.todobom.opennotescanner.helpers.Quadrilateral;
import com.todobom.opennotescanner.helpers.ScanFilterMode;
import com.todobom.opennotescanner.helpers.ScannedDocument;
import com.todobom.opennotescanner.helpers.Utils;
import com.todobom.opennotescanner.views.HUDCanvasView;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfByte;
import org.opencv.core.MatOfPoint;
import org.opencv.core.MatOfPoint2f;
import org.opencv.core.Point;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;

/**
 * Created by allgood on 05/03/16.
 */
public class ImageProcessor extends Handler {

    private static final String TAG = "ImageProcessor";
    private final OpenNoteScannerActivity mMainActivity;
    private boolean mBugRotate;
    private boolean colorMode = false;
    private boolean filterMode = true;
    private ScanFilterMode activeFilterPreset = ScanFilterMode.SHADOW_FREE;
    private static final double COLOR_GAIN = 1.5;   // contrast
    private static final double COLOR_BIAS = 0.0;   // brightness
    private static final int COLOR_THRESH = 110;    // threshold
    private Size mPreviewSize;
    private Point[] mPreviewPoints;
    private double mDocumentAspectRatio;

    private final Paint mAreaFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mAreaBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mDetectFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mDetectBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final HashMap<String, Long> pageHistory = new HashMap<>();
    private final QRCodeMultiReader qrCodeMultiReader = new QRCodeMultiReader();

    public ImageProcessor(Looper looper, OpenNoteScannerActivity mainActivity) {
        super(looper);
        mMainActivity = mainActivity;

        mAreaFillPaint.setColor(Color.argb(64, 255, 255, 255));
        mAreaBorderPaint.setColor(Color.argb(48, 255, 255, 255));
        mAreaBorderPaint.setStyle(Paint.Style.STROKE);
        mAreaBorderPaint.setStrokeWidth(5f);

        mDetectFillPaint.setColor(Color.argb(64, 0, 230, 118));
        mDetectBorderPaint.setColor(Color.rgb(0, 230, 118));
        mDetectBorderPaint.setStyle(Paint.Style.STROKE);
        mDetectBorderPaint.setStrokeWidth(6f);

        reloadPreferences();
    }

    public void reloadPreferences() {
        SharedPreferences sharedPref = PreferenceManager.getDefaultSharedPreferences(mMainActivity);
        mBugRotate = sharedPref.getBoolean("bug_rotate", false);
        colorMode = mMainActivity.isColorMode();
        filterMode = mMainActivity.isFilterMode();
        activeFilterPreset = mMainActivity.getCurrentFilterMode();

        String docPageFormat = sharedPref.getString("document_page_format", "0");
        mDocumentAspectRatio = 0.0;
        if ("0.0001".equals(docPageFormat)) {
            float customPageWidth = Utils.parsePositiveFloat(sharedPref.getString("custom_pageformat_width", "0"));
            float customPageHeight = Utils.parsePositiveFloat(sharedPref.getString("custom_pageformat_height", "0"));
            if (customPageWidth > 0f && customPageHeight > 0f) {
                mDocumentAspectRatio = (double) customPageHeight / (double) customPageWidth;
            }
        } else {
            mDocumentAspectRatio = Utils.parsePositiveFloat(docPageFormat);
        }
    }

    @Override
    public void handleMessage(@NonNull Message msg) {
        if (!(msg.obj instanceof OpenNoteMessage)) {
            return;
        }
        OpenNoteMessage obj = (OpenNoteMessage) msg.obj;
        String command = obj.getCommand();

        if ("previewFrame".equals(command) && obj.getObj() instanceof PreviewFrame) {
            processPreviewFrame((PreviewFrame) obj.getObj());
        } else if ("pictureTaken".equals(command) && obj.getObj() instanceof byte[]) {
            processPicture((byte[]) obj.getObj());
        } else if ("colorMode".equals(command) && obj.getObj() instanceof Boolean) {
            colorMode = (Boolean) obj.getObj();
        } else if ("filterMode".equals(command) && obj.getObj() instanceof Boolean) {
            filterMode = (Boolean) obj.getObj();
        } else if ("filterPreset".equals(command) && obj.getObj() instanceof ScanFilterMode) {
            activeFilterPreset = (ScanFilterMode) obj.getObj();
        }
    }

    private void processPreviewFrame(PreviewFrame previewFrame) {
        Mat frame = previewFrame.getFrame();
        try {
            if (frame == null || frame.empty()) {
                return;
            }

            boolean autoMode = previewFrame.isAutoMode();
            boolean previewOnly = previewFrame.isPreviewOnly();

            boolean qrOk = false;
            String currentQR = null;
            // Only pay ZXing QR decode cost when auto mode is enabled.
            if (autoMode) {
                Result[] results = {};
                try {
                    results = zxing(frame);
                } catch (ChecksumException | FormatException e) {
                    Log.d(TAG, "QR decode skipped: " + e.getMessage());
                }

                for (Result result : results) {
                    String qrText = result.getText();
                    if (Utils.isMatch(qrText, "^P.. V.. S[0-9]+") && checkQR(qrText)) {
                        Log.d(TAG, "QR Code valid: " + qrText);
                        qrOk = true;
                        currentQR = qrText;
                        break;
                    }
                }
            }

            if (detectPreviewDocument(frame) && ((!autoMode && !previewOnly) || (autoMode && qrOk))) {
                mMainActivity.waitSpinnerVisible();
                mMainActivity.requestPicture();
                if (qrOk && currentQR != null) {
                    pageHistory.put(currentQR, new Date().getTime() / 1000L);
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error processing preview frame", t);
        } finally {
            if (frame != null) {
                frame.release();
            }
            mMainActivity.setImageProcessorBusy(false);
        }
    }

    public void processPicture(byte[] jpegData) {
        MatOfByte encoded = null;
        Mat img = null;
        ScannedDocument doc = null;
        try {
            if (jpegData == null || jpegData.length == 0) {
                return;
            }
            encoded = new MatOfByte(jpegData);
            // Always decode to 3-channel BGR (CV_8UC3) for consistent downstream processing.
            img = Imgcodecs.imdecode(encoded, Imgcodecs.IMREAD_COLOR);
            if (img == null || img.empty()) {
                Log.e(TAG, "processPicture: failed to decode JPEG bytes");
                mMainActivity.notifyImageSaveFailed();
                return;
            }

            Log.d(TAG, "processPicture - decoded image " + img.width() + "x" + img.height() + " ch=" + img.channels());

            if (mBugRotate) {
                Core.flip(img, img, -1);
            }

            doc = detectDocument(img);
            mMainActivity.saveDocument(doc);
        } catch (Throwable t) {
            Log.e(TAG, "Error processing captured picture", t);
            mMainActivity.notifyImageSaveFailed();
        } finally {
            if (doc != null) {
                doc.release();
            } else if (img != null) {
                img.release();
            }
            if (encoded != null) {
                encoded.release();
            }
            mMainActivity.setImageProcessorBusy(false);
            mMainActivity.setAttemptToFocus(false);
            mMainActivity.waitSpinnerInvisible();
        }
    }

    private ScannedDocument detectDocument(Mat inputBgr) {
        ArrayList<MatOfPoint> contours = findContours(inputBgr);
        ScannedDocument sd = new ScannedDocument(inputBgr);
        Quadrilateral quad = getQuadrilateral(contours, inputBgr.size());

        // Release all contours except the one kept in Quadrilateral.
        MatOfPoint keptContour = quad != null ? quad.getContour() : null;
        for (MatOfPoint c : contours) {
            if (c != keptContour) {
                c.release();
            }
        }

        Mat doc;
        if (quad != null) {
            sd.setQuadrilateral(quad);
            sd.setPreviewPoints(mPreviewPoints);
            sd.setPreviewSize(mPreviewSize);
            doc = fourPointTransform(inputBgr, quad.getPoints());
        } else {
            doc = new Mat();
            inputBgr.copyTo(doc);
        }

        Mat enhanced = DocumentEnhanceEngine.applyFilter(doc, activeFilterPreset, 0f, 1f);
        doc.release();
        sd.setProcessed(enhanced);
        return sd;
    }

    private boolean checkQR(String qrCode) {
        Long last = pageHistory.get(qrCode);
        return !(last != null && last > (new Date().getTime() / 1000L) - 15L);
    }

    private boolean detectPreviewDocument(Mat inputRgba) {
        ArrayList<MatOfPoint> contours = findContours(inputRgba);
        Quadrilateral quad = getQuadrilateral(contours, inputRgba.size());

        for (MatOfPoint c : contours) {
            c.release();
        }

        mPreviewPoints = null;
        mPreviewSize = inputRgba.size();
        drawDocumentArea(mPreviewSize);

        if (quad != null) {
            Point[] rescaledPoints = new Point[4];
            double ratio = inputRgba.size().height / 500.0;

            for (int i = 0; i < 4; i++) {
                int x = (int) (quad.getPoints()[i].x * ratio);
                int y = (int) (quad.getPoints()[i].y * ratio);
                if (mBugRotate) {
                    rescaledPoints[(i + 2) % 4] = new Point(
                            Math.abs(x - mPreviewSize.width),
                            Math.abs(y - mPreviewSize.height)
                    );
                } else {
                    rescaledPoints[i] = new Point(x, y);
                }
            }

            mPreviewPoints = rescaledPoints;
            drawDocumentBox(mPreviewPoints, mPreviewSize);
            return true;
        }

        HUDCanvasView hud = mMainActivity.getHUD();
        if (hud != null) {
            hud.clear();
            mMainActivity.invalidateHUD();
        }
        mMainActivity.onDocumentDetectionStateChanged(false);
        return false;
    }

    private void drawDocumentArea(Size stdSize) {
        HUDCanvasView hud = mMainActivity.getHUD();
        if (hud == null) return;

        if (mDocumentAspectRatio <= 0.0) {
            hud.setDocumentBoxShape(null, null, null);
            return;
        }

        float previewWidth = (float) stdSize.height;
        float previewHeight = (float) stdSize.width;
        if (previewWidth <= 0f || previewHeight <= 0f) return;

        Path path = new Path();
        path.moveTo(0, 0);
        path.lineTo(previewWidth, 0);
        path.lineTo(previewWidth, previewHeight);
        path.lineTo(0, previewHeight);
        path.close();

        int[] documentArea = Utils.getDocumentArea((int) previewHeight, (int) previewWidth, mMainActivity);

        path.moveTo(documentArea[1], documentArea[0]);
        path.lineTo(documentArea[1], documentArea[2]);
        path.lineTo(documentArea[3], documentArea[2]);
        path.lineTo(documentArea[3], documentArea[0]);
        path.close();
        path.setFillType(Path.FillType.EVEN_ODD);

        PathShape newBox = new PathShape(path, previewWidth, previewHeight);
        hud.setDocumentBoxShape(newBox, mAreaFillPaint, mAreaBorderPaint);
        mMainActivity.invalidateHUD();
    }

    private void drawDocumentBox(Point[] points, Size stdSize) {
        HUDCanvasView hud = mMainActivity.getHUD();
        if (hud == null) return;

        float previewWidth = (float) stdSize.height;
        float previewHeight = (float) stdSize.width;
        if (previewWidth <= 0f || previewHeight <= 0f) return;

        float[] norm = new float[] {
                (previewWidth - (float) points[0].y) / previewWidth, (float) points[0].x / previewHeight,
                (previewWidth - (float) points[1].y) / previewWidth, (float) points[1].x / previewHeight,
                (previewWidth - (float) points[2].y) / previewWidth, (float) points[2].x / previewHeight,
                (previewWidth - (float) points[3].y) / previewWidth, (float) points[3].x / previewHeight
        };

        hud.clear();
        hud.setDetectedQuadNormalized(norm);
        mMainActivity.invalidateHUD();
        mMainActivity.onDocumentDetectionStateChanged(true);
    }

    private Quadrilateral getQuadrilateral(ArrayList<MatOfPoint> contours, Size srcSize) {
        if (srcSize.height <= 0 || srcSize.width <= 0) return null;

        double ratio = srcSize.height / 500.0;
        int height = Math.max(1, (int) (srcSize.height / ratio));
        int width = Math.max(1, (int) (srcSize.width / ratio));
        Size size = new Size(width, height);

        for (MatOfPoint c : contours) {
            MatOfPoint2f c2f = new MatOfPoint2f(c.toArray());
            MatOfPoint2f approx = new MatOfPoint2f();
            try {
                double peri = Imgproc.arcLength(c2f, true);
                Imgproc.approxPolyDP(c2f, approx, 0.02 * peri, true);
                Point[] points = approx.toArray();
                if (points.length == 4) {
                    Point[] foundPoints = sortPoints(points);
                    if (insideHotArea(foundPoints, size)) {
                        return new Quadrilateral(c, foundPoints);
                    }
                }
            } finally {
                c2f.release();
                approx.release();
            }
        }
        return null;
    }

    private Point[] sortPoints(Point[] src) {
        ArrayList<Point> srcPoints = new ArrayList<>(Arrays.asList(src));
        Point[] result = {null, null, null, null};

        Comparator<Point> sumComparator = (lhs, rhs) -> Double.compare(lhs.y + lhs.x, rhs.y + rhs.x);
        Comparator<Point> diffComparator = (lhs, rhs) -> Double.compare(lhs.y - lhs.x, rhs.y - rhs.x);

        result[0] = Collections.min(srcPoints, sumComparator);
        result[2] = Collections.max(srcPoints, sumComparator);
        result[1] = Collections.min(srcPoints, diffComparator);
        result[3] = Collections.max(srcPoints, diffComparator);
        return result;
    }

    private boolean insideHotArea(Point[] rp, Size size) {
        int[] hotArea = Utils.getHotArea((int) size.width, (int) size.height, this.mMainActivity);
        return (
                rp[0].x <= hotArea[0] && rp[0].y <= hotArea[1]
                        && rp[1].x >= hotArea[2] && rp[1].y <= hotArea[1]
                        && rp[2].x >= hotArea[2] && rp[2].y >= hotArea[3]
                        && rp[3].x <= hotArea[0] && rp[3].y >= hotArea[3]
        );
    }

    private void enhanceDocument(Mat src) {
        if (src == null || src.empty()) return;

        int channels = src.channels();
        if (channels == 4) {
            Imgproc.cvtColor(src, src, Imgproc.COLOR_BGRA2BGR);
            channels = 3;
        }

        if (colorMode && filterMode && channels == 3) {
            src.convertTo(src, -1, COLOR_GAIN, COLOR_BIAS);
            Mat mask = new Mat(src.size(), CvType.CV_8UC1);
            Mat copy = new Mat();
            try {
                Imgproc.cvtColor(src, mask, Imgproc.COLOR_BGR2GRAY);
                src.copyTo(copy);

                Imgproc.adaptiveThreshold(
                        mask, mask, 255,
                        Imgproc.ADAPTIVE_THRESH_MEAN_C,
                        Imgproc.THRESH_BINARY_INV, 225, 15
                );

                src.setTo(new Scalar(255, 255, 255));
                copy.copyTo(src, mask);
            } finally {
                copy.release();
                mask.release();
            }
            colorThresh(src, COLOR_THRESH);
        } else if (!colorMode) {
            if (channels == 3) {
                Imgproc.cvtColor(src, src, Imgproc.COLOR_BGR2GRAY);
            }
            if (filterMode) {
                Imgproc.adaptiveThreshold(
                        src, src, 255,
                        Imgproc.ADAPTIVE_THRESH_MEAN_C,
                        Imgproc.THRESH_BINARY, 225, 15
                );
            }
        }
    }

    /**
     * Special color threshold algorithm. Requires a 3-channel 8-bit image (CV_8UC3).
     */
    private void colorThresh(Mat src, int threshold) {
        if (src.channels() != 3 || src.depth() != CvType.CV_8U) {
            return;
        }
        int totalBytes = (int) (src.total() * src.channels());
        if (totalBytes <= 0) return;

        byte[] d = new byte[totalBytes];
        src.get(0, 0, d);

        for (int i = 0; i < totalBytes; i += 3) {
            int c0 = d[i] & 0xff;
            int c1 = d[i + 1] & 0xff;
            int c2 = d[i + 2] & 0xff;

            if (c0 == 255 && c1 == 255 && c2 == 255) {
                continue;
            }

            double max = Math.max(Math.max(c0, c1), c2);
            double mean = (c0 + c1 + c2) / 3.0;

            if (max > threshold && mean < max * 0.8) {
                double scale = 255.0 / max;
                d[i] = (byte) Math.min(255, (int) (c0 * scale));
                d[i + 1] = (byte) Math.min(255, (int) (c1 * scale));
                d[i + 2] = (byte) Math.min(255, (int) (c2 * scale));
            } else {
                d[i] = 0;
                d[i + 1] = 0;
                d[i + 2] = 0;
            }
        }
        src.put(0, 0, d);
    }

    @NonNull
    private Mat fourPointTransform(Mat src, Point[] pts) {
        double ratio = src.size().height / 500.0;

        Point tl = pts[0];
        Point tr = pts[1];
        Point br = pts[2];
        Point bl = pts[3];

        double widthA = Math.hypot(br.x - bl.x, br.y - bl.y);
        double widthB = Math.hypot(tr.x - tl.x, tr.y - tl.y);
        double dw = Math.max(widthA, widthB) * ratio;
        int maxWidth = Math.max(1, (int) dw);

        double heightA = Math.hypot(tr.x - br.x, tr.y - br.y);
        double heightB = Math.hypot(tl.x - bl.x, tl.y - bl.y);
        double dh = Math.max(heightA, heightB) * ratio;
        int maxHeight = Math.max(1, (int) dh);

        Mat doc = new Mat(maxHeight, maxWidth, src.type());
        Mat srcMat = new Mat(4, 1, CvType.CV_32FC2);
        Mat dstMat = new Mat(4, 1, CvType.CV_32FC2);
        Mat transform = null;
        try {
            srcMat.put(0, 0,
                    tl.x * ratio, tl.y * ratio,
                    tr.x * ratio, tr.y * ratio,
                    br.x * ratio, br.y * ratio,
                    bl.x * ratio, bl.y * ratio
            );
            dstMat.put(0, 0, 0.0, 0.0, dw, 0.0, dw, dh, 0.0, dh);
            transform = Imgproc.getPerspectiveTransform(srcMat, dstMat);
            Imgproc.warpPerspective(src, doc, transform, doc.size());
        } finally {
            srcMat.release();
            dstMat.release();
            if (transform != null) {
                transform.release();
            }
        }
        return doc;
    }

    private ArrayList<MatOfPoint> findContours(Mat src) {
        ArrayList<MatOfPoint> contours = new ArrayList<>();
        if (src == null || src.empty() || src.size().height <= 0 || src.size().width <= 0) {
            return contours;
        }

        double ratio = src.size().height / 500.0;
        int height = Math.max(1, (int) (src.size().height / ratio));
        int width = Math.max(1, (int) (src.size().width / ratio));
        Size size = new Size(width, height);

        Mat resizedImage = new Mat();
        Mat grayImage = new Mat();
        Mat cannedImage = new Mat();
        Mat hierarchy = new Mat();
        try {
            Imgproc.resize(src, resizedImage, size);
            int ch = resizedImage.channels();
            if (ch == 4) {
                Imgproc.cvtColor(resizedImage, grayImage, Imgproc.COLOR_RGBA2GRAY);
            } else if (ch == 3) {
                Imgproc.cvtColor(resizedImage, grayImage, Imgproc.COLOR_BGR2GRAY);
            } else {
                resizedImage.copyTo(grayImage);
            }
            Imgproc.GaussianBlur(grayImage, grayImage, new Size(5, 5), 0);
            Imgproc.Canny(grayImage, cannedImage, 75, 200);
            Imgproc.findContours(cannedImage, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE);
            Collections.sort(contours, (lhs, rhs) -> Double.compare(Imgproc.contourArea(rhs), Imgproc.contourArea(lhs)));
        } finally {
            hierarchy.release();
            resizedImage.release();
            grayImage.release();
            cannedImage.release();
        }
        return contours;
    }

    public Result[] zxing(Mat inputImage) throws ChecksumException, FormatException {
        int w = inputImage.width();
        int h = inputImage.height();
        if (w < 8 || h < 8) {
            return new Result[0];
        }

        int rowStart;
        int rowEnd;
        int colStart;
        int colEnd;
        if (mBugRotate) {
            rowStart = Math.max(0, h - h / 4);
            rowEnd = h;
            colStart = 0;
            colEnd = Math.min(w, Math.max(1, w / 2 - h / 4));
        } else {
            rowStart = 0;
            rowEnd = Math.max(1, h / 4);
            colStart = Math.max(0, Math.min(w - 1, w / 2 + h / 4));
            colEnd = w;
        }
        if (rowEnd <= rowStart || colEnd <= colStart) {
            return new Result[0];
        }

        Mat southEast = null;
        Bitmap bMap = null;
        try {
            southEast = inputImage.submat(rowStart, rowEnd, colStart, colEnd);
            bMap = Bitmap.createBitmap(southEast.width(), southEast.height(), Bitmap.Config.ARGB_8888);
            org.opencv.android.Utils.matToBitmap(southEast, bMap);
            int bw = bMap.getWidth();
            int bh = bMap.getHeight();
            int[] intArray = new int[bw * bh];
            bMap.getPixels(intArray, 0, bw, 0, 0, bw, bh);

            LuminanceSource source = new RGBLuminanceSource(bw, bh, intArray);
            BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(source));
            try {
                return qrCodeMultiReader.decodeMultiple(bitmap);
            } catch (NotFoundException e) {
                return new Result[0];
            }
        } finally {
            if (southEast != null) {
                southEast.release();
            }
            if (bMap != null && !bMap.isRecycled()) {
                bMap.recycle();
            }
        }
    }

    public void setBugRotate(boolean bugRotate) {
        mBugRotate = bugRotate;
    }
}
