package net.kdt.pojavlaunch;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;

/**
 * PC 런처의 대기 화면처럼 게임 준비 중 은월 엠블럼이 회전하는 오버레이.
 */
public final class EunwolLaunchOverlay {
    private static WeakReference<View> sOverlay;
    private static WeakReference<TextView> sStatus;
    private static WeakReference<ImageView> sLogo;
    private static ObjectAnimator sAnimator;

    private EunwolLaunchOverlay() {
    }

    public static void attach(Activity activity) {
        View overlay = activity.findViewById(R.id.eunwol_launch_wait_overlay);
        TextView status = activity.findViewById(R.id.eunwol_launch_wait_status);
        ImageView logo = activity.findViewById(R.id.eunwol_launch_wait_logo);
        sOverlay = new WeakReference<>(overlay);
        sStatus = new WeakReference<>(status);
        sLogo = new WeakReference<>(logo);
        if (overlay != null) overlay.setVisibility(View.VISIBLE);
        startAnimation(logo);
    }

    private static void startAnimation(ImageView logo) {
        if (logo == null) return;
        if (sAnimator != null) sAnimator.cancel();
        sAnimator = ObjectAnimator.ofFloat(logo, View.ROTATION_Y, 0f, 360f);
        sAnimator.setDuration(2200L);
        sAnimator.setRepeatCount(ObjectAnimator.INFINITE);
        sAnimator.setInterpolator(new LinearInterpolator());
        sAnimator.start();
    }

    public static void setStatus(Activity activity, String text) {
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            TextView view = sStatus == null ? null : sStatus.get();
            if (view != null) view.setText(text);
        });
    }

    public static void hideAfter(Activity activity, long delayMs) {
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            View overlay = sOverlay == null ? null : sOverlay.get();
            if (overlay != null) overlay.postDelayed(EunwolLaunchOverlay::hide, delayMs);
        });
    }

    public static void hide() {
        if (sAnimator != null) {
            sAnimator.cancel();
            sAnimator = null;
        }
        View overlay = sOverlay == null ? null : sOverlay.get();
        if (overlay != null) {
            overlay.setVisibility(View.GONE);
            // 회전축 상태를 초기화해 다음 실행에서 자연스럽게 다시 시작한다.
            ImageView logo = sLogo == null ? null : sLogo.get();
            if (logo != null) logo.setRotationY(0f);
        }
    }
}
