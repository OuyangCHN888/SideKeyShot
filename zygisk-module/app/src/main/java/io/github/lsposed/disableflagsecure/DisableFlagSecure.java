package io.github.lsposed.disableflagsecure;

import android.util.Log;
import android.view.SurfaceView;
import android.view.Window;
import android.view.WindowManager;

import java.lang.reflect.Method;

import io.github.lsposed.disableflagsecure.hook.Hook;

/**
 * App-process only FLAG_SECURE cleaner.
 *
 * The native Zygisk layer only starts this class for packages listed in
 * whitelist.txt. At that point we are already inside the target app process,
 * so hooking the framework Window APIs is enough to remove FLAG_SECURE before
 * WindowManager creates the secure surface.
 */
public final class DisableFlagSecure {
    private static final String TAG = "FlagSecureWhitelist";

    private DisableFlagSecure() {
    }

    // Called from native after LSPlant and the embedded dex are ready.
    public static void onProcessStart(String processName, boolean isSystemServer) {
        if (isSystemServer) {
            return;
        }
        try {
            hookWindow();
            hookSurfaceView();
            hookWindowManagerGlobal();
            hookSurfaceTransaction();
            Log.i(TAG, "hooks installed in " + processName);
        } catch (Throwable t) {
            Log.e(TAG, "hook installation failed in " + processName, t);
        }
    }

    private static void hookWindow() {
        try {
            Method setFlags = Window.class.getDeclaredMethod("setFlags", int.class, int.class);
            Hook.hook(setFlags).intercept(chain -> {
                int flags = (Integer) chain.getArg(0);
                flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                return chain.proceed(new Object[]{flags, chain.getArg(1)});
            });
            Log.i(TAG, "Window.setFlags hooked");
        } catch (Throwable t) {
            Log.e(TAG, "Window.setFlags hook failed", t);
        }

        try {
            Method addFlags = Window.class.getDeclaredMethod("addFlags", int.class);
            Hook.hook(addFlags).intercept(chain -> {
                int flags = (Integer) chain.getArg(0);
                flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                return chain.proceed(new Object[]{flags});
            });
            Log.i(TAG, "Window.addFlags hooked");
        } catch (Throwable t) {
            Log.e(TAG, "Window.addFlags hook failed", t);
        }
    }

    private static void hookSurfaceView() {
        try {
            Method setSecure = SurfaceView.class.getDeclaredMethod("setSecure", boolean.class);
            Hook.hook(setSecure).intercept(chain -> {
                Log.i(TAG, "SurfaceView.setSecure -> false");
                return chain.proceed(new Object[]{Boolean.FALSE});
            });
            Log.i(TAG, "SurfaceView.setSecure hooked");
        } catch (Throwable t) {
            Log.e(TAG, "SurfaceView.setSecure hook failed", t);
        }
    }

    private static void hookWindowManagerGlobal() {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            int count = 0;
            for (Method method : wmg.getDeclaredMethods()) {
                if (!method.getName().equals("addView")
                        && !method.getName().equals("updateViewLayout")) {
                    continue;
                }
                Hook.hook(method).intercept(chain -> {
                    for (Object arg : chain.getArgs()) {
                        if (arg instanceof WindowManager.LayoutParams) {
                            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                            lp.flags &= ~WindowManager.LayoutParams.FLAG_SECURE;
                        }
                    }
                    return chain.proceed();
                });
                count++;
            }
            Log.i(TAG, "WindowManagerGlobal hooked: " + count);
        } catch (Throwable t) {
            Log.e(TAG, "WindowManagerGlobal hook failed", t);
        }
    }

    private static void hookSurfaceTransaction() {
        try {
            Class<?> transaction = Class.forName("android.view.SurfaceControl$Transaction");
            for (Method method : transaction.getDeclaredMethods()) {
                if (!method.getName().equals("setSecure")
                        || method.getParameterCount() != 1
                        || method.getParameterTypes()[0] != boolean.class) {
                    continue;
                }
                Hook.hook(method).intercept(chain -> {
                    Log.i(TAG, "SurfaceControl.Transaction.setSecure -> false");
                    return chain.proceed(new Object[]{Boolean.FALSE});
                });
                Log.i(TAG, "SurfaceControl.Transaction.setSecure hooked");
                return;
            }
        } catch (Throwable t) {
            Log.e(TAG, "SurfaceControl.Transaction.setSecure hook failed", t);
        }
    }
}
