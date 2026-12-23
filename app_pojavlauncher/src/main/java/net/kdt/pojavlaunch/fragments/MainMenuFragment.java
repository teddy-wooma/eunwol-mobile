package net.kdt.pojavlaunch.fragments;

import static net.kdt.pojavlaunch.Tools.hasMods;
import static net.kdt.pojavlaunch.Tools.hasNoOnlineProfileDialog;
import static net.kdt.pojavlaunch.Tools.hasOnlineProfile;
import static net.kdt.pojavlaunch.Tools.openPath;
import static net.kdt.pojavlaunch.Tools.shareLog;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.kdt.mcgui.mcAccountSpinner;
import com.kdt.mcgui.mcVersionSpinner;

import net.kdt.pojavlaunch.CustomControlsActivity;
import net.kdt.pojavlaunch.PojavProfile;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.extra.ExtraConstants;
import net.kdt.pojavlaunch.extra.ExtraCore;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.progresskeeper.ProgressKeeper;
import net.kdt.pojavlaunch.value.MinecraftAccount;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.List;

public class MainMenuFragment extends Fragment {
    public static final String TAG = "MainMenuFragment";

    private static final int MENU_ADD_ACCOUNT = 1;
    private static final int MENU_WIKI = 2;
    private static final int MENU_DISCORD = 3;
    private static final int MENU_CUSTOM_CONTROLS = 4;
    private static final int MENU_INSTALL_JAR = 5;
    private static final int MENU_INSTALL_JAR_ADVANCED = 6;
    private static final int MENU_SHARE_LOGS = 7;
    private static final int MENU_OPEN_FILES = 8;

    private mcVersionSpinner mVersionSpinner;
    private mcAccountSpinner mAccountSpinner;
    private LinearLayout mSlotMain;
    private LinearLayout mSlotAlt;
    private TextView mSlotMainName;
    private TextView mSlotAltName;
    private TextView mStatusDot;

    private final Handler mRefreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshSlots();
            if (isAdded() && isResumed()) mRefreshHandler.postDelayed(this, 1000L);
        }
    };

    public MainMenuFragment(){
        super(R.layout.fragment_launcher);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        mVersionSpinner = view.findViewById(R.id.mc_version_spinner);
        mAccountSpinner = requireActivity().findViewById(R.id.account_spinner);
        mSlotMain = view.findViewById(R.id.landing_slot_main);
        mSlotAlt = view.findViewById(R.id.landing_slot_alt);
        mSlotMainName = view.findViewById(R.id.landing_slot_main_name);
        mSlotAltName = view.findViewById(R.id.landing_slot_alt_name);
        mStatusDot = view.findViewById(R.id.landing_status_dot);
        // PC 랜딩처럼 상단 계정 영역이 별하늘 위에 바로 놓이도록 기본 상태바/로그인 선을 제거한다.
        mAccountSpinner.setBackgroundColor(Color.TRANSPARENT);
        mAccountSpinner.setShowLoginBar(false);

        ImageButton editProfileButton = view.findViewById(R.id.edit_profile_button);
        Button logsButton = view.findViewById(R.id.landing_logs_button);
        View moreButton = view.findViewById(R.id.landing_more_button);

        mSlotMain.setOnClickListener(v -> {
            if (mAccountSpinner.getSelectedAccount() == null) {
                ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
            } else {
                launchGame();
            }
        });
        mSlotAlt.setOnClickListener(v -> {
            MinecraftAccount alt = findAltAccount();
            if (alt == null) {
                ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
            } else {
                selectAccountAndLaunch(alt);
            }
        });

        editProfileButton.setOnClickListener(v -> mVersionSpinner.openProfileEditor(requireActivity()));
        logsButton.setOnClickListener(v -> shareLog(requireContext()));
        moreButton.setOnClickListener(this::showMoreMenu);

        refreshSlots();
    }

    private void launchGame() {
        if (hasMods("sodium") && !(LauncherPreferences.DEFAULT_PREF.getBoolean("sodium_override", false))) {
            new AlertDialog.Builder(requireContext())
                    .setTitle(R.string.sodium_warning_title)
                    .setMessage(R.string.sodium_warning_message)
                    .setNeutralButton(R.string.delete_sodium, (d, w) -> {
                        Tools.deleteSodiumMods();
                        ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true);
                    })
                    .create()
                    .show();
        } else {
            ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true);
        }
    }

    private MinecraftAccount findAltAccount() {
        MinecraftAccount current = mAccountSpinner.getSelectedAccount();
        if (current == null) return null;
        List<MinecraftAccount> accounts = PojavProfile.getAllProfiles();
        for (MinecraftAccount account : accounts) {
            if (account != null && !current.username.equals(account.username)) return account;
        }
        return null;
    }

    private void selectAccountAndLaunch(MinecraftAccount account) {
        List<String> names = PojavProfile.getAllProfilesList();
        int index = names.indexOf(account.username);
        if (index < 0) return;
        mAccountSpinner.setSelection(index + 1, true);
        mAccountSpinner.postDelayed(() -> {
            refreshSlots();
            launchGame();
        }, 900L);
    }

    private void refreshSlots() {
        if (mAccountSpinner == null || getContext() == null) return;
        MinecraftAccount current = mAccountSpinner.getSelectedAccount();
        MinecraftAccount alt = findAltAccount();
        mSlotMainName.setText(current != null ? current.username : "계정 추가");
        mSlotAltName.setText(alt != null ? alt.username : "계정 추가");
        mStatusDot.setTextColor(Color.parseColor(Tools.isOnline(requireContext()) ? "#7ED957" : "#FFB84D"));
    }

    private void showMoreMenu(View anchor) {
        PopupMenu popup = new PopupMenu(requireContext(), anchor);
        Menu menu = popup.getMenu();
        menu.add(0, MENU_ADD_ACCOUNT, 0, "계정 추가");
        menu.add(0, MENU_WIKI, 1, "위키");
        menu.add(0, MENU_DISCORD, 2, "Discord");
        menu.add(0, MENU_CUSTOM_CONTROLS, 3, "사용자 지정 조작");
        menu.add(0, MENU_INSTALL_JAR, 4, "JAR 파일 실행");
        menu.add(0, MENU_INSTALL_JAR_ADVANCED, 5, "JAR 파일 실행 (커스텀 인수)");
        menu.add(0, MENU_OPEN_FILES, 6, "게임 디렉터리 열기");
        menu.add(0, MENU_SHARE_LOGS, 7, "로그 파일 공유");
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case MENU_ADD_ACCOUNT:
                    ExtraCore.setValue(ExtraConstants.SELECT_AUTH_METHOD, true);
                    return true;
                case MENU_WIKI:
                    Tools.openURL(requireActivity(), Tools.URL_HOME);
                    return true;
                case MENU_DISCORD:
                    Tools.openURL(requireActivity(), getString(R.string.discord_invite));
                    return true;
                case MENU_CUSTOM_CONTROLS:
                    startActivity(new Intent(requireContext(), CustomControlsActivity.class));
                    return true;
                case MENU_INSTALL_JAR:
                    runInstallerWithConfirmation(false);
                    return true;
                case MENU_INSTALL_JAR_ADVANCED:
                    runInstallerWithConfirmation(true);
                    return true;
                case MENU_OPEN_FILES:
                    openCurrentProfileDirectory();
                    return true;
                case MENU_SHARE_LOGS:
                    shareLog(requireContext());
                    return true;
                default:
                    return false;
            }
        });
        popup.show();
    }

    private void openCurrentProfileDirectory() {
        if (Tools.isDemoProfile(requireContext())) {
            hasNoOnlineProfileDialog(requireActivity(), getString(R.string.demo_unsupported), getString(R.string.change_account));
        } else if (!hasOnlineProfile()) {
            hasNoOnlineProfileDialog(requireActivity());
        } else {
            openPath(requireContext(), getCurrentProfileDirectory(), false);
        }
    }

    private File getCurrentProfileDirectory() {
        String currentProfile = LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        if (!Tools.isValidString(currentProfile)) return new File(Tools.DIR_GAME_NEW);
        LauncherProfiles.load();
        MinecraftProfile profileObject = LauncherProfiles.mainProfileJson.profiles.get(currentProfile);
        if (profileObject == null) return new File(Tools.DIR_GAME_NEW);
        return Tools.getGameDirPath(profileObject);
    }

    @Override
    public void onResume() {
        super.onResume();
        mVersionSpinner.reloadProfiles();
        mRefreshHandler.removeCallbacks(mRefreshRunnable);
        mRefreshHandler.postDelayed(mRefreshRunnable, 300L);
    }

    @Override
    public void onPause() {
        super.onPause();
        mRefreshHandler.removeCallbacks(mRefreshRunnable);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mRefreshHandler.removeCallbacks(mRefreshRunnable);
    }

    private void runInstallerWithConfirmation(boolean isCustomArgs) {
        if (ProgressKeeper.getTaskCount() == 0)
            Tools.installMod(requireActivity(), isCustomArgs);
        else
            Toast.makeText(requireContext(), R.string.tasks_ongoing, Toast.LENGTH_LONG).show();
    }
}
