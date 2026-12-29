package local.sidekeyshot;

import android.content.Context;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * 透明触摸层：屏幕上完全看不见，但能接手指。
 * 拖动 -> 移动 SurfaceControl 图层；轻点 -> 交给 ShotService 判断落在哪个按钮上。
 */
final class TouchLayer {
    interface Mover {
        void onMove(int x, int y);

        void onDone(int x, int y);

        void onTap(int x, int y);
    }

    private final WindowManager windows;
    private final WindowManager.LayoutParams params;
    private final View view;
    private final Mover mover;
    private final float slop;
    private int preferredX;
    private int preferredY;
    private boolean attached;

    private TouchLayer(Context context, int x, int y, int width, int height, Mover mover) {
        this.mover = mover;
        windows = context.getSystemService(WindowManager.class);
        slop = Math.round(8 * context.getResources().getDisplayMetrics().density);
        view = new View(context);
        // 必须是“画了点东西但不透明度极低”，纯透明窗口会被系统从输入区域排除
        view.setBackgroundColor(0x01000000);
        params = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(0);
        preferredX = x;
        preferredY = y;
        fitToScreen();
        params.alpha = 1f;
        params.setTitle("ovl-java-touch");
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private float downX;
            private float downY;
            private int startX;
            private int startY;
            private boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        downX = event.getX();
                        downY = event.getY();
                        startX = params.x;
                        startY = params.y;
                        dragging = true;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging) return false;
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) < slop) return true;
                        moveTo(startX + Math.round(dx), startY + Math.round(dy));
                        return true;
                    case MotionEvent.ACTION_UP:
                        boolean tapped = dragging && Math.hypot(event.getRawX() - downRawX,
                                event.getRawY() - downRawY) < slop;
                        dragging = false;
                        mover.onDone(preferredX, preferredY);
                        if (tapped) mover.onTap(Math.round(downX), Math.round(downY));
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        dragging = false;
                        mover.onDone(preferredX, preferredY);
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    static TouchLayer create(Context context, int x, int y, int width, int height, Mover mover) {
        TouchLayer layer = new TouchLayer(context, x, y, width, height, mover);
        layer.windows.addView(layer.view, layer.params);
        layer.attached = true;
        return layer;
    }

    /** 同时更新尺寸和坐标，收起后可回到上次拖动的位置。 */
    void setSize(int width, int height) {
        if (params.width == width && params.height == height) return;
        params.width = width;
        params.height = height;
        fitToScreen();
        if (attached) windows.updateViewLayout(view, params);
    }

    private void fitToScreen() {
        params.x = OverlayBridge.clampX(preferredX, params.width);
        params.y = OverlayBridge.clampY(preferredY, params.height);
    }

    private void moveTo(int x, int y) {
        x = OverlayBridge.clampX(x, params.width);
        y = OverlayBridge.clampY(y, params.height);
        if (params.x == x && params.y == y) return;
        preferredX = x;
        preferredY = y;
        params.x = x;
        params.y = y;
        if (attached) {
            windows.updateViewLayout(view, params);
            mover.onMove(x, y);
        }
    }

    void close() {
        if (!attached) return;
        attached = false;
        windows.removeViewImmediate(view);
    }
}

