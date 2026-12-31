package io.github.akenari011.wifi7hotspot;

import android.util.Log;

import io.github.libxposed.api.XposedModule;

/**
 * Modern libxposed API 101/102 module entry.
 * Scopes (META-INF/xposed/scope.list):
 *   - system               -> onSystemServerStarting
 *   - com.android.settings -> onPackageReady
 */
public final class ModuleEntry extends XposedModule {
    private boolean mTargetProcess;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        String proc = param.getProcessName();
        boolean isSys = param.isSystemServer();
        mTargetProcess = isSys || "com.android.settings".equals(proc);
        if (!mTargetProcess) {
            detach();
            return;
        }
        log(Log.INFO, Config.TAG, "Module loaded in process=" + proc
                + " systemServer=" + isSys
                + " framework=" + getFrameworkName() + " " + getFrameworkVersion()
                + " api=" + getApiVersion());
    }

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        if (!mTargetProcess) return;
        WifiServerHook.init(this, param.getClassLoader());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!mTargetProcess) return;
        if ("com.android.settings".equals(param.getPackageName())) {
            EditTetherUiHook.init(this, param.getClassLoader());
        }
    }
}
