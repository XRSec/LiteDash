package com.example.zashcontainer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Obsidian Glass Design System tokens, dimension helpers, and crisp custom vector drawables.
 */
public final class LiteDashTheme {

    // Core Obsidian Glass palette
    public static final int BG_OBSIDIAN = Color.parseColor("#0A0D14");
    public static final int SURFACE_SHEET = Color.parseColor("#F50E131F");
    public static final int SURFACE_CARD = Color.parseColor("#141B29");
    public static final int SURFACE_CARD_ACTIVE = Color.parseColor("#112625");
    public static final int SURFACE_ELEVATED = Color.parseColor("#1A2334");
    public static final int SURFACE_INPUT = Color.parseColor("#0F1522");
    public static final int SURFACE_GLASS_HUD = Color.parseColor("#EB0C111C");
    public static final int SURFACE_FAB = Color.parseColor("#E60D1320");

    // Subtle 1dp glass strokes
    public static final int BORDER_SUBTLE = Color.parseColor("#243046");
    public static final int BORDER_GLASS = Color.parseColor("#33445E");
    public static final int BORDER_ACCENT = Color.parseColor("#10B981");
    public static final int BORDER_ICE = Color.parseColor("#38BDF8");
    public static final int BORDER_DANGER = Color.parseColor("#4D232A");

    // Brand accents (Emerald + Ice Blue)
    public static final int ACCENT_EMERALD = Color.parseColor("#10B981");
    public static final int ACCENT_EMERALD_DARK = Color.parseColor("#059669");
    public static final int ACCENT_EMERALD_SOFT = Color.parseColor("#16342A");
    public static final int ACCENT_ICE = Color.parseColor("#38BDF8");
    public static final int ACCENT_ICE_SOFT = Color.parseColor("#13283D");
    public static final int ACCENT_AMBER = Color.parseColor("#F59E0B");
    public static final int ACCENT_AMBER_SOFT = Color.parseColor("#2B2212");
    public static final int ACCENT_VIOLET = Color.parseColor("#A78BFA");
    public static final int ACCENT_VIOLET_SOFT = Color.parseColor("#211A36");
    public static final int ACCENT_DANGER = Color.parseColor("#F87171");
    public static final int ACCENT_DANGER_SOLID = Color.parseColor("#DC2626");
    public static final int ACCENT_DANGER_SOFT = Color.parseColor("#2A1519");

    // Typography hierarchy
    public static final int TEXT_PRIMARY = Color.parseColor("#F1F5F9");
    public static final int TEXT_SECONDARY = Color.parseColor("#94A3B8");
    public static final int TEXT_MUTED = Color.parseColor("#64748B");

    public static final int[][] AVATAR_GRADIENTS = new int[][]{
            { Color.parseColor("#059669"), Color.parseColor("#10B981") },
            { Color.parseColor("#0284C7"), Color.parseColor("#38BDF8") },
            { Color.parseColor("#4F46E5"), Color.parseColor("#818CF8") },
            { Color.parseColor("#7C3AED"), Color.parseColor("#C084FC") },
            { Color.parseColor("#D97706"), Color.parseColor("#F59E0B") },
            { Color.parseColor("#0D9488"), Color.parseColor("#2DD4BF") }
    };

    public enum IconType {
        COMPASS_BOLT,
        CLOSE,
        REFRESH,
        BACK,
        FORWARD,
        DESKTOP,
        MOBILE,
        HOME,
        GRID,
        SLIDERS,
        SEARCH,
        PLUS,
        EDIT,
        GLOBE,
        CHEVRON_LEFT,
        CHEVRON_RIGHT,
        SHIELD,
        TRASH,
        COPY,
        EXTERNAL,
        BACKUP,
        MORE_HORIZONTAL
    }

    private LiteDashTheme() {}

    public static int dp(Context context, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()
        ));
    }

    public static float dpf(Context context, float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()
        );
    }

    public static Drawable createIcon(Context context, IconType type, int color, float sizeDp) {
        int px = dp(context, sizeDp);
        return new VectorIconDrawable(type, color, px, dpf(context, 1.8f));
    }

    private static final class VectorIconDrawable extends Drawable {
        private final IconType type;
        private final Paint paint;
        private final Paint fillPaint;
        private final int sizePx;

        VectorIconDrawable(IconType type, int color, int sizePx, float strokeWidth) {
            this.type = type;
            this.sizePx = sizePx;
            this.paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            this.paint.setColor(color);
            this.paint.setStyle(Paint.Style.STROKE);
            this.paint.setStrokeWidth(strokeWidth);
            this.paint.setStrokeCap(Paint.Cap.ROUND);
            this.paint.setStrokeJoin(Paint.Join.ROUND);

            this.fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            this.fillPaint.setColor(color);
            this.fillPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            if (s <= 0) s = sizePx;
            float ox = b.left + (b.width() - s) / 2f;
            float oy = b.top + (b.height() - s) / 2f;
            float u = s / 24f;

            canvas.save();
            canvas.translate(ox, oy);

            Path p = new Path();
            switch (type) {
                case COMPASS_BOLT: {
                    // Geometric diamond/compass emblem representing LiteDash
                    p.moveTo(12 * u, 3.5f * u);
                    p.lineTo(19.5f * u, 12 * u);
                    p.lineTo(12 * u, 20.5f * u);
                    p.lineTo(4.5f * u, 12 * u);
                    p.close();
                    canvas.drawPath(p, paint);
                    canvas.drawCircle(12 * u, 12 * u, 2.3f * u, fillPaint);
                    break;
                }
                case CLOSE: {
                    canvas.drawLine(6.5f * u, 6.5f * u, 17.5f * u, 17.5f * u, paint);
                    canvas.drawLine(17.5f * u, 6.5f * u, 6.5f * u, 17.5f * u, paint);
                    break;
                }
                case REFRESH: {
                    RectF arc = new RectF(5 * u, 5 * u, 19 * u, 19 * u);
                    canvas.drawArc(arc, -45, 290, false, paint);
                    p.moveTo(16.5f * u, 4.8f * u);
                    p.lineTo(19.5f * u, 7.6f * u);
                    p.lineTo(15.5f * u, 8.6f * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case BACK: {
                    canvas.drawLine(18 * u, 12 * u, 6 * u, 12 * u, paint);
                    p.moveTo(11.5f * u, 6.5f * u);
                    p.lineTo(6 * u, 12 * u);
                    p.lineTo(11.5f * u, 17.5f * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case FORWARD: {
                    canvas.drawLine(6 * u, 12 * u, 18 * u, 12 * u, paint);
                    p.moveTo(12.5f * u, 6.5f * u);
                    p.lineTo(18 * u, 12 * u);
                    p.lineTo(12.5f * u, 17.5f * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case DESKTOP: {
                    canvas.drawRoundRect(new RectF(3.5f * u, 5 * u, 20.5f * u, 15.5f * u), 2 * u, 2 * u, paint);
                    canvas.drawLine(8.5f * u, 19.5f * u, 15.5f * u, 19.5f * u, paint);
                    canvas.drawLine(12 * u, 15.5f * u, 12 * u, 19.5f * u, paint);
                    break;
                }
                case MOBILE: {
                    canvas.drawRoundRect(new RectF(7 * u, 3.5f * u, 17 * u, 20.5f * u), 2.5f * u, 2.5f * u, paint);
                    canvas.drawCircle(12 * u, 17.5f * u, 1.0f * u, fillPaint);
                    break;
                }
                case HOME: {
                    p.moveTo(4.5f * u, 11 * u);
                    p.lineTo(12 * u, 4.5f * u);
                    p.lineTo(19.5f * u, 11 * u);
                    canvas.drawPath(p, paint);
                    Path body = new Path();
                    body.moveTo(6.5f * u, 10 * u);
                    body.lineTo(6.5f * u, 19 * u);
                    body.lineTo(17.5f * u, 19 * u);
                    body.lineTo(17.5f * u, 10 * u);
                    canvas.drawPath(body, paint);
                    break;
                }
                case GRID: {
                    canvas.drawRoundRect(new RectF(4.5f * u, 4.5f * u, 10.5f * u, 10.5f * u), 1.6f * u, 1.6f * u, paint);
                    canvas.drawRoundRect(new RectF(13.5f * u, 4.5f * u, 19.5f * u, 10.5f * u), 1.6f * u, 1.6f * u, paint);
                    canvas.drawRoundRect(new RectF(4.5f * u, 13.5f * u, 10.5f * u, 19.5f * u), 1.6f * u, 1.6f * u, paint);
                    canvas.drawRoundRect(new RectF(13.5f * u, 13.5f * u, 19.5f * u, 19.5f * u), 1.6f * u, 1.6f * u, paint);
                    break;
                }
                case SLIDERS: {
                    canvas.drawLine(4.5f * u, 7.5f * u, 19.5f * u, 7.5f * u, paint);
                    canvas.drawLine(4.5f * u, 12 * u, 19.5f * u, 12 * u, paint);
                    canvas.drawLine(4.5f * u, 16.5f * u, 19.5f * u, 16.5f * u, paint);
                    canvas.drawCircle(9 * u, 7.5f * u, 2f * u, fillPaint);
                    canvas.drawCircle(15 * u, 12 * u, 2f * u, fillPaint);
                    canvas.drawCircle(10.5f * u, 16.5f * u, 2f * u, fillPaint);
                    break;
                }
                case SEARCH: {
                    canvas.drawCircle(10.8f * u, 10.8f * u, 5.8f * u, paint);
                    canvas.drawLine(15.2f * u, 15.2f * u, 19.5f * u, 19.5f * u, paint);
                    break;
                }
                case PLUS: {
                    canvas.drawLine(12 * u, 5.5f * u, 12 * u, 18.5f * u, paint);
                    canvas.drawLine(5.5f * u, 12 * u, 18.5f * u, 12 * u, paint);
                    break;
                }
                case EDIT: {
                    p.moveTo(15.5f * u, 5 * u);
                    p.lineTo(19 * u, 8.5f * u);
                    p.lineTo(9 * u, 18.5f * u);
                    p.lineTo(5 * u, 19 * u);
                    p.lineTo(5.5f * u, 15 * u);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                }
                case GLOBE: {
                    canvas.drawCircle(12 * u, 12 * u, 8 * u, paint);
                    canvas.drawOval(new RectF(8.2f * u, 4 * u, 15.8f * u, 20 * u), paint);
                    canvas.drawLine(4.5f * u, 12 * u, 19.5f * u, 12 * u, paint);
                    break;
                }
                case CHEVRON_LEFT: {
                    p.moveTo(14.5f * u, 6.5f * u);
                    p.lineTo(9 * u, 12 * u);
                    p.lineTo(14.5f * u, 17.5f * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case CHEVRON_RIGHT: {
                    p.moveTo(9.5f * u, 6.5f * u);
                    p.lineTo(15 * u, 12 * u);
                    p.lineTo(9.5f * u, 17.5f * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case SHIELD: {
                    p.moveTo(12 * u, 4 * u);
                    p.lineTo(18.5f * u, 6.8f * u);
                    p.lineTo(18.5f * u, 12.2f * u);
                    p.quadTo(18.5f * u, 17.5f * u, 12 * u, 20 * u);
                    p.quadTo(5.5f * u, 17.5f * u, 5.5f * u, 12.2f * u);
                    p.lineTo(5.5f * u, 6.8f * u);
                    p.close();
                    canvas.drawPath(p, paint);
                    break;
                }
                case TRASH: {
                    canvas.drawLine(5 * u, 7 * u, 19 * u, 7 * u, paint);
                    canvas.drawRoundRect(new RectF(7 * u, 7 * u, 17 * u, 19.5f * u), 1.5f * u, 1.5f * u, paint);
                    canvas.drawLine(9.5f * u, 4.5f * u, 14.5f * u, 4.5f * u, paint);
                    break;
                }
                case COPY: {
                    canvas.drawRoundRect(new RectF(8.5f * u, 8.5f * u, 19 * u, 19 * u), 2 * u, 2 * u, paint);
                    canvas.drawRoundRect(new RectF(5 * u, 5 * u, 15.5f * u, 15.5f * u), 2 * u, 2 * u, paint);
                    break;
                }
                case EXTERNAL: {
                    canvas.drawLine(13 * u, 5 * u, 19 * u, 5 * u, paint);
                    canvas.drawLine(19 * u, 5 * u, 19 * u, 11 * u, paint);
                    canvas.drawLine(11 * u, 13 * u, 19 * u, 5 * u, paint);
                    p.moveTo(15 * u, 13 * u);
                    p.lineTo(15 * u, 18.5f * u);
                    p.lineTo(5.5f * u, 18.5f * u);
                    p.lineTo(5.5f * u, 9 * u);
                    p.lineTo(11 * u, 9 * u);
                    canvas.drawPath(p, paint);
                    break;
                }
                case BACKUP: {
                    canvas.drawLine(12 * u, 5 * u, 12 * u, 14.5f * u, paint);
                    p.moveTo(8.5f * u, 11 * u);
                    p.lineTo(12 * u, 14.5f * u);
                    p.lineTo(15.5f * u, 11 * u);
                    canvas.drawPath(p, paint);
                    Path tray = new Path();
                    tray.moveTo(5.5f * u, 15.5f * u);
                    tray.lineTo(5.5f * u, 18.5f * u);
                    tray.lineTo(18.5f * u, 18.5f * u);
                    tray.lineTo(18.5f * u, 15.5f * u);
                    canvas.drawPath(tray, paint);
                    break;
                }
                case MORE_HORIZONTAL: {
                    canvas.drawCircle(6.5f * u, 12 * u, 1.65f * u, fillPaint);
                    canvas.drawCircle(12 * u, 12 * u, 1.65f * u, fillPaint);
                    canvas.drawCircle(17.5f * u, 12 * u, 1.65f * u, fillPaint);
                    break;
                }
            }
            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
