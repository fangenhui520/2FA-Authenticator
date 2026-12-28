package com.logan.auth2fa;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.security.keystore.*;
import android.text.InputType;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

public class MainActivity extends Activity {
    static class Account {
        String name = "", issuer = "", secret = "", algo = "SHA1", type = "totp";
        int digits = 6, period = 30; long counter = 0;
        JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("name", name); o.put("issuer", issuer); o.put("secret", secret);
            o.put("algo", algo); o.put("type", type); o.put("digits", digits);
            o.put("period", period); o.put("counter", counter); return o;
        }
        static Account fromJson(JSONObject o) {
            Account a = new Account();
            a.name = o.optString("name"); a.issuer = o.optString("issuer");
            a.secret = o.optString("secret"); a.algo = o.optString("algo", "SHA1");
            a.type = o.optString("type", "totp"); a.digits = o.optInt("digits", 6);
            a.period = o.optInt("period", 30); a.counter = o.optLong("counter", 0);
            return a;
        }
        String label() { return issuer.isEmpty() ? name : issuer + " · " + name; }
    }

    final List<Account> accounts = new ArrayList<>();
    long timeOffsetMs = 0; long lastSyncMs = 0; TextView timeView;
    long correctedNowMs() { return System.currentTimeMillis() + timeOffsetMs; }
    LinearLayout listBox; TextView emptyView; ScrollView scrollView; boolean dragging = false; boolean pressing = false; int selectedIdx = -1;
    TextView barTitle; Button addBtn, backupBtn, editBtn, deleteBtn, doneBtn; int savedScroll = -1; Handler handler = new Handler(Looper.getMainLooper());
    final Runnable ticker = new Runnable() { public void run() { render(); handler.postDelayed(this, 250); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // 全面屏 / edge-to-edge
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (android.os.Build.VERSION.SDK_INT >= 28)
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        android.content.SharedPreferences tp = getSharedPreferences("time", MODE_PRIVATE);
        timeOffsetMs = tp.getLong("offset", 0); lastSyncMs = tp.getLong("syncedAt", 0);
        load();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(242, 245, 250));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(20), dp(20), dp(14), dp(14));
        GradientDrawable hd = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.rgb(22, 78, 190), Color.rgb(38, 120, 235)});
        bar.setBackground(hd);
        TextView title = new TextView(this);
        title.setText("2FA 验证器"); title.setTextSize(25); title.setTypeface(Typeface.DEFAULT_BOLD); title.setLetterSpacing(0.03f);
        title.setTextColor(Color.WHITE);
        title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        barTitle = title;
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        addBtn = barBtn("＋ 添加", v -> showAddMenu());
        backupBtn = barBtn("备份", v -> showBackupMenu());
        editBtn = barBtn("修改", v -> { if (selectedIdx >= 0) showRename(selectedIdx); });
        deleteBtn = barBtn("删除", v -> { if (selectedIdx >= 0) confirmDelete(selectedIdx); });
        doneBtn = barBtn("完成", v -> clearSelection());
        editBtn.setVisibility(View.GONE); deleteBtn.setVisibility(View.GONE); doneBtn.setVisibility(View.GONE);
        bar.addView(addBtn); bar.addView(backupBtn);
        bar.addView(editBtn); bar.addView(doneBtn);
        root.addView(bar);
        timeView = new TextView(this);
        timeView.setTextSize(12); timeView.setTextColor(Color.rgb(110, 118, 132));
        timeView.setPadding(dp(20), dp(10), dp(20), dp(4));
        timeView.setOnClickListener(v -> syncTime(true));
        root.addView(timeView);
        updateTimeView();
        ScrollView scroll = new ScrollView(this); scrollView = scroll;
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(14), dp(6), dp(14), dp(24));
        emptyView = new TextView(this);
        emptyView.setText("还没有账号\n点右上角「＋ 添加」：手动输入密钥、粘贴 otpauth 链接，\n或粘贴 Google 验证器的导出链接批量导入。");
        emptyView.setTextColor(Color.GRAY); emptyView.setPadding(dp(8), dp(40), dp(8), 0);
        emptyView.setGravity(Gravity.CENTER);
        scroll.addView(listBox);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            bar.setPadding(dp(20), dp(20) + insets.getSystemWindowInsetTop(), dp(14), dp(14));
            listBox.setPadding(dp(14), dp(6), dp(14), dp(24) + insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
        render();
        if (System.currentTimeMillis() - lastSyncMs > 6 * 3600_000L) syncTime(false);
    }
    @Override protected void onResume() { super.onResume(); handler.post(ticker); }
    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(ticker); }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    Button barBtn(String t, View.OnClickListener l) {
        Button btn = new Button(this); btn.setText(t); btn.setOnClickListener(l);
        btn.setTextColor(Color.WHITE); btn.setTextSize(13); btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(false); btn.setMinWidth(0); btn.setMinimumWidth(0);
        btn.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Color.argb(46, 255, 255, 255));
        pill.setCornerRadius(dp(20));
        pill.setStroke(dp(1), Color.argb(90, 255, 255, 255));
        btn.setBackground(pill);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(8); btn.setLayoutParams(lp);
        return btn;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    android.graphics.drawable.Drawable rainbowProgress() {
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(Color.rgb(232, 236, 244)); bgd.setCornerRadius(dp(4));
        GradientDrawable fg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Color.rgb(255,59,48), Color.rgb(255,149,0), Color.rgb(255,204,0),
                      Color.rgb(52,199,89), Color.rgb(0,122,255), Color.rgb(175,82,222)});
        fg.setCornerRadius(dp(4));
        android.graphics.drawable.ClipDrawable clip =
            new android.graphics.drawable.ClipDrawable(fg, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layer =
            new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bgd, clip});
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }
    void render() {
        if (dragging || pressing) return;
        if (savedScroll < 0 && scrollView != null) savedScroll = scrollView.getScrollY();
        listBox.removeAllViews();
        if (accounts.isEmpty()) { listBox.addView(emptyView); return; }
        long now = correctedNowMs() / 1000;
        for (int i = 0; i < accounts.size(); i++) {
            Account a = accounts.get(i); final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(18), dp(16), dp(18), dp(14));
            GradientDrawable cd = new GradientDrawable();
            boolean sel = idx == selectedIdx;
            cd.setColor(sel ? Color.rgb(232, 240, 255) : Color.WHITE); cd.setCornerRadius(dp(20));
            cd.setStroke(dp(sel ? 2 : 1), sel ? Color.rgb(25, 90, 200) : Color.rgb(228, 232, 240));
            card.setBackground(cd); card.setElevation(dp(3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(12); card.setLayoutParams(lp);
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
            TextView avatar = new TextView(this);
            String ini = a.label().trim().isEmpty() ? "?" : a.label().trim().substring(0, 1).toUpperCase();
            avatar.setText(ini); avatar.setTextColor(Color.WHITE); avatar.setTextSize(16);
            avatar.setTypeface(Typeface.DEFAULT_BOLD); avatar.setGravity(Gravity.CENTER);
            GradientDrawable av = new GradientDrawable(); av.setShape(GradientDrawable.OVAL);
            int[] palette = {0xFF195AC8, 0xFF0E9F6E, 0xFFD64570, 0xFFF59E0B, 0xFF7C3AED, 0xFF0891B2};
            av.setColor(palette[Math.abs(a.label().hashCode()) % palette.length]);
            avatar.setBackground(av);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(38), dp(38));
            alp.rightMargin = dp(12); avatar.setLayoutParams(alp);
            head.addView(avatar);
            TextView name = new TextView(this);
            name.setText(a.label()); name.setTextSize(15); name.setTextColor(Color.rgb(40, 46, 60));
            name.setTypeface(Typeface.DEFAULT_BOLD); name.setLetterSpacing(0.02f);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(name);
            card.addView(head);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            TextView code = new TextView(this);
            String c;
            try { c = generate(a, now); } catch (Exception e) { c = "密钥错误"; }
            code.setText(c.length() == 6 ? c.substring(0, 3) + " " + c.substring(3) : c);
            code.setTextSize(32); code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD); code.setLetterSpacing(0.06f);
            code.setTextColor(Color.rgb(25, 90, 200));
            row.addView(code, new LinearLayout.LayoutParams(0, -2, 1));
            TextView remain = new TextView(this);
            if (a.type.equals("hotp")) remain.setText("计数 " + a.counter);
            else {
                long left = a.period - (now % a.period);
                remain.setText(left + "s");
                remain.setTextColor(left <= 5 ? Color.rgb(210, 40, 40) : Color.GRAY);
            }
            remain.setTextSize(15); row.addView(remain);
            card.addView(row);
            if (!a.type.equals("hotp")) {
                ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(a.period * 10);
                long elapsed = (correctedNowMs() % (a.period * 1000L)) / 100;
                pb.setProgress((int) (a.period * 10 - elapsed));
                pb.setProgressDrawable(rainbowProgress());
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(5));
                plp.topMargin = dp(10); pb.setLayoutParams(plp);
                card.addView(pb);
            }
            final String raw = c;
            card.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("code", raw));
                toast("已复制 " + raw);
                if (a.type.equals("hotp")) { a.counter++; save(); render(); }
            });
            attachDrag(card, idx);
            listBox.addView(card);
        }
        if (savedScroll >= 0) {
            final int sy = savedScroll; savedScroll = -1;
            scrollView.post(() -> scrollView.scrollTo(0, sy));
        }
    }
    void attachDrag(View card, int idx) {
        final float[] start = new float[2];
        final boolean[] down = {false};
        final Runnable[] longPress = new Runnable[1];
        card.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN: {
                    down[0] = true; pressing = true;
                    start[0] = e.getRawX(); start[1] = e.getRawY();
                    longPress[0] = () -> {
                        if (!down[0]) return;
                        dragging = true;
                        selectedIdx = idx; updateBar();
                        card.setElevation(dp(10));
                        card.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        android.view.ViewParent par = card.getParent();
                        while (par != null) { par.requestDisallowInterceptTouchEvent(true); par = par.getParent(); }
                    };
                    handler.postDelayed(longPress[0], 400);
                    return false;
                }
                case android.view.MotionEvent.ACTION_MOVE: {
                    if (dragging) {
                        card.setTranslationY(e.getRawY() - start[1]);
                        return true;
                    }
                    if (Math.abs(e.getRawY() - start[1]) > dp(10) || Math.abs(e.getRawX() - start[0]) > dp(10))
                        handler.removeCallbacks(longPress[0]);
                    return false;
                }
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL: {
                    down[0] = false; pressing = false;
                    handler.removeCallbacks(longPress[0]);
                    if (!dragging) return false;
                    float dy = e.getRawY() - start[1];
                    int target = idx;
                    int center = card.getTop() + card.getHeight() / 2 + (int) dy;
                    for (int i = 0; i < listBox.getChildCount(); i++) {
                        View child = listBox.getChildAt(i);
                        if (center > child.getTop() && center < child.getBottom()) { target = i; break; }
                        if (center >= child.getBottom()) target = i;
                    }
                    card.setTranslationY(0);
                    card.setElevation(dp(3));
                    dragging = false;
                    if (target != idx && target >= 0 && target < accounts.size()) {
                        Account moved = accounts.remove(idx);
                        accounts.add(target, moved);
                        selectedIdx = target; updateBar();
                        save();
                        savedScroll = scrollView.getScrollY();
                    }
                    render();
                    return true;
                }
            }
            return false;
        });
    }

    // ---------- TOTP ----------
    static byte[] base32Decode(String s) {
        s = s.toUpperCase().replaceAll("[\\s-]", "").replaceAll("=+$", "");
        String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0, bits = 0;
        for (char ch : s.toCharArray()) {
            int v = alpha.indexOf(ch);
            if (v < 0) throw new IllegalArgumentException("bad base32");
            buffer = (buffer << 5) | v; bits += 5;
            if (bits >= 8) { out.write((buffer >> (bits - 8)) & 0xFF); bits -= 8; }
        }
        return out.toByteArray();
    }
    static String base32Encode(byte[] data) {
        String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        StringBuilder sb = new StringBuilder(); int buffer = 0, bits = 0;
        for (byte by : data) {
            buffer = (buffer << 8) | (by & 0xFF); bits += 8;
            while (bits >= 5) { sb.append(alpha.charAt((buffer >> (bits - 5)) & 31)); bits -= 5; }
        }
        if (bits > 0) sb.append(alpha.charAt((buffer << (5 - bits)) & 31));
        return sb.toString();
    }
    static String generate(Account a, long nowSec) throws Exception {
        long counter = a.type.equals("hotp") ? a.counter : nowSec / a.period;
        byte[] msg = new byte[8];
        for (int i = 7; i >= 0; i--) { msg[i] = (byte) (counter & 0xFF); counter >>= 8; }
        String macAlgo = a.algo.equals("SHA256") ? "HmacSHA256" : a.algo.equals("SHA512") ? "HmacSHA512" : "HmacSHA1";
        Mac mac = Mac.getInstance(macAlgo);
        mac.init(new SecretKeySpec(base32Decode(a.secret), macAlgo));
        byte[] hash = mac.doFinal(msg);
        int off = hash[hash.length - 1] & 0x0F;
        int bin = ((hash[off] & 0x7F) << 24) | ((hash[off + 1] & 0xFF) << 16) | ((hash[off + 2] & 0xFF) << 8) | (hash[off + 3] & 0xFF);
        int mod = (int) Math.pow(10, a.digits);
        return String.format(Locale.US, "%0" + a.digits + "d", bin % mod);
    }

    // ---------- storage (Keystore AES-GCM) ----------
    SecretKey keystoreKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
        if (!ks.containsAlias("auth2fa")) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder("auth2fa", KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            kg.generateKey();
        }
        return ((KeyStore.SecretKeyEntry) ks.getEntry("auth2fa", null)).getSecretKey();
    }
    void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Account a : accounts) arr.put(a.toJson());
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, keystoreKey());
            byte[] enc = c.doFinal(arr.toString().getBytes(StandardCharsets.UTF_8));
            getSharedPreferences("vault", MODE_PRIVATE).edit()
                .putString("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP))
                .putString("data", Base64.encodeToString(enc, Base64.NO_WRAP)).apply();
        } catch (Exception e) { toast("保存失败：" + e.getMessage()); }
    }
    void load() {
        try {
            SharedPreferences sp = getSharedPreferences("vault", MODE_PRIVATE);
            String data = sp.getString("data", null); if (data == null) return;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, keystoreKey(),
                new GCMParameterSpec(128, Base64.decode(sp.getString("iv", ""), Base64.NO_WRAP)));
            JSONArray arr = new JSONArray(new String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) accounts.add(Account.fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
    }

    // ---------- add / import ----------
    void updateTimeView() {
        if (timeView == null) return;
        if (lastSyncMs == 0) timeView.setText("时间未校正 · 点这里在线校时");
        else {
            String when = new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new java.util.Date(lastSyncMs));
            String off = Math.abs(timeOffsetMs) < 500 ? "与网络时间一致"
                : "已修正 " + String.format(java.util.Locale.CHINA, "%+.1f", timeOffsetMs / 1000.0) + " 秒";
            timeView.setText("✓ 已校时 " + when + " · " + off + " · 点这里重新校时");
        }
    }
    void syncTime(boolean manual) {
        if (manual) toast("正在校时…");
        new Thread(() -> {
            Long serverMs = null;
            for (String host : new String[]{"ntp.aliyun.com", "pool.ntp.org", "time.windows.com"}) {
                serverMs = sntp(host);
                if (serverMs != null) break;
            }
            if (serverMs == null) serverMs = httpsDate();
            if (serverMs == null) {
                runOnUiThread(() -> { if (manual) toast("校时失败，检查网络"); updateTimeView(); });
                return;
            }
            timeOffsetMs = serverMs - System.currentTimeMillis();
            lastSyncMs = System.currentTimeMillis();
            getSharedPreferences("time", MODE_PRIVATE).edit()
                .putLong("offset", timeOffsetMs).putLong("syncedAt", lastSyncMs).apply();
            runOnUiThread(() -> { updateTimeView(); render();
                if (manual) toast("校时完成，偏差 " + String.format(java.util.Locale.CHINA, "%+.1f", timeOffsetMs / 1000.0) + " 秒"); });
        }).start();
    }
    static Long sntp(String host) {
        try {
            java.net.DatagramSocket sock = new java.net.DatagramSocket();
            sock.setSoTimeout(3000);
            byte[] buf = new byte[48]; buf[0] = 0x1B;
            java.net.InetAddress addr = java.net.InetAddress.getByName(host);
            long t0 = System.currentTimeMillis();
            sock.send(new java.net.DatagramPacket(buf, 48, addr, 123));
            java.net.DatagramPacket resp = new java.net.DatagramPacket(buf, 48);
            sock.receive(resp);
            long t1 = System.currentTimeMillis();
            sock.close();
            long secs = ((buf[40] & 0xFFL) << 24) | ((buf[41] & 0xFFL) << 16) | ((buf[42] & 0xFFL) << 8) | (buf[43] & 0xFFL);
            long frac = ((buf[44] & 0xFFL) << 24) | ((buf[45] & 0xFFL) << 16) | ((buf[46] & 0xFFL) << 8) | (buf[47] & 0xFFL);
            long server = (secs - 2208988800L) * 1000 + frac * 1000 / 4294967296L;
            return server + (t1 - t0) / 2;
        } catch (Exception e) { return null; }
    }
    static Long httpsDate() {
        for (String u : new String[]{"https://www.baidu.com", "https://www.google.com"}) {
            try {
                long t0 = System.currentTimeMillis();
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                c.setRequestMethod("HEAD"); c.setConnectTimeout(4000); c.setReadTimeout(4000);
                c.connect();
                long date = c.getDate();
                long t1 = System.currentTimeMillis();
                c.disconnect();
                if (date > 0) return date + (t1 - t0) / 2;
            } catch (Exception ignored) {}
        }
        return null;
    }
    void updateBar() {
        boolean sel = selectedIdx >= 0 && selectedIdx < accounts.size();
        if (!sel) selectedIdx = -1;
        barTitle.setText(sel ? accounts.get(selectedIdx).label() : "2FA 验证器");
        addBtn.setVisibility(sel ? View.GONE : View.VISIBLE);
        backupBtn.setVisibility(sel ? View.GONE : View.VISIBLE);
        editBtn.setVisibility(sel ? View.VISIBLE : View.GONE);
        deleteBtn.setVisibility(sel ? View.VISIBLE : View.GONE);
        doneBtn.setVisibility(sel ? View.VISIBLE : View.GONE);
    }
    void clearSelection() { selectedIdx = -1; updateBar(); render(); }
    @Override public void onBackPressed() {
        if (selectedIdx >= 0) clearSelection();
        else super.onBackPressed();
    }
    void showCardMenu(int idx) {
        Account a = accounts.get(idx);
        new AlertDialog.Builder(this).setTitle(a.label())
            .setItems(new String[]{"修改名称", "删除账号"}, (d, w) -> {
                if (w == 0) showRename(idx); else confirmDelete(idx);
            }).show();
    }

    void showRename(int idx) {
        Account a = accounts.get(idx);
        EditText et = new EditText(this);
        et.setText(a.name); et.setHint("名称"); et.setSingleLine(true);
        et.setSelection(et.getText().length());
        EditText iss = new EditText(this);
        iss.setText(a.issuer); iss.setHint("发行方（可空）"); iss.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et); box.addView(iss);
        new AlertDialog.Builder(this).setTitle("修改名称").setView(box)
            .setPositiveButton("保存", (d, w) -> {
                String n = et.getText().toString().trim();
                if (!n.isEmpty()) a.name = n;
                a.issuer = iss.getText().toString().trim();
                save(); updateBar(); render(); toast("已保存");
            }).setNeutralButton("删除账号", (d, w) -> confirmDelete(idx))
            .setNegativeButton("取消", null).show();
    }

    void confirmDelete(int idx) {
        Account a = accounts.get(idx);
        new AlertDialog.Builder(this).setTitle("删除账号？")
            .setMessage(a.label() + "\n删除后密钥就没了，没备份的话找不回来。")
            .setPositiveButton("删除", (d, w) -> { accounts.remove(idx); selectedIdx = -1; save(); updateBar(); render(); toast("已删除"); })
            .setNegativeButton("取消", null).show();
    }

    void showAddMenu() {
        String[] items = {"扫码添加", "手动输入密钥", "粘贴 otpauth 链接", "导入 Google 验证器（导出链接）"};
        new AlertDialog.Builder(this).setTitle("添加账号").setItems(items, (d, w) -> {
            if (w == 0) startScan(); else if (w == 1) showManual(); else showPaste(w == 3);
        }).show();
    }
    EditText input(String hint, boolean multi) {
        EditText e = new EditText(this); e.setHint(hint);
        if (multi) { e.setMinLines(3); e.setGravity(Gravity.TOP); }
        return e;
    }
    static final int REQ_SCAN = 103;
    void startScan() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 7);
            return;
        }
        startActivityForResult(new Intent(this, ScanActivity.class), REQ_SCAN);
    }
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == 7 && grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) startScan();
        else if (code == 7) toast("没给相机权限，扫不了码");
    }
    void importQrText(String text) {
        try {
            List<Account> got = text.startsWith("otpauth-migration://")
                ? parseMigration(text) : Arrays.asList(parseOtpauth(text));
            int added = 0;
            for (Account a : got) {
                boolean dup = false;
                for (Account x : accounts) if (x.secret.equals(a.secret) && x.label().equals(a.label())) dup = true;
                if (!dup) { accounts.add(a); added++; }
            }
            save(); render(); toast("导入 " + added + " 个账号");
        } catch (Exception ex) { toast("这个二维码不是验证器账号"); }
    }
    void showManual() {
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = input("账号名（如 GitHub / 邮箱）", false);
        EditText secret = input("密钥（Base32）", false);
        box.addView(name); box.addView(secret);
        new AlertDialog.Builder(this).setTitle("手动添加").setView(box)
            .setPositiveButton("添加", (d, w) -> {
                Account a = new Account();
                a.name = name.getText().toString().trim();
                a.secret = secret.getText().toString().trim().toUpperCase().replaceAll("[\\s-]", "");
                if (a.name.isEmpty() || a.secret.isEmpty()) { toast("名字和密钥都要填"); return; }
                try { generate(a, correctedNowMs() / 1000); }
                catch (Exception e) { toast("密钥格式不对"); return; }
                accounts.add(a); save(); render(); toast("已添加");
            }).setNegativeButton("取消", null).show();
    }
    void showPaste(boolean google) {
        EditText e = input(google ? "粘贴 otpauth-migration://offline?data=... 链接" : "粘贴 otpauth://totp/... 链接", true);
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(e);
        new AlertDialog.Builder(this).setTitle(google ? "导入 Google 验证器" : "粘贴链接添加")
            .setMessage(google ? "在 Google 验证器里：菜单 → 转移账号 → 导出账号，扫码得到的链接粘贴到这里（可用任意扫码 App 读出链接文本）。" : null)
            .setView(box)
            .setPositiveButton("导入", (d, w) -> {
                String text = e.getText().toString().trim();
                try {
                    List<Account> got = google || text.startsWith("otpauth-migration://")
                        ? parseMigration(text) : Arrays.asList(parseOtpauth(text));
                    int added = 0;
                    for (Account a : got) {
                        boolean dup = false;
                        for (Account x : accounts) if (x.secret.equals(a.secret) && x.label().equals(a.label())) dup = true;
                        if (!dup) { accounts.add(a); added++; }
                    }
                    save(); render(); toast("导入 " + added + " 个账号");
                } catch (Exception ex) { toast("解析失败，检查链接是否完整"); }
            }).setNegativeButton("取消", null).show();
    }
    static Map<String, String> query(String q) throws Exception {
        Map<String, String> m = new HashMap<>();
        if (q == null) return m;
        for (String p : q.split("&")) {
            int i = p.indexOf('=');
            if (i > 0) m.put(URLDecoder.decode(p.substring(0, i), "UTF-8"), URLDecoder.decode(p.substring(i + 1), "UTF-8"));
        }
        return m;
    }
    static Account parseOtpauth(String uri) throws Exception {
        URI u = new URI(uri);
        Account a = new Account();
        a.type = u.getHost() != null && u.getHost().equals("hotp") ? "hotp" : "totp";
        String label = URLDecoder.decode(u.getPath().replaceFirst("^/", ""), "UTF-8");
        Map<String, String> q = query(u.getRawQuery());
        a.secret = q.getOrDefault("secret", "").toUpperCase().replaceAll("[\\s-]", "");
        a.issuer = q.getOrDefault("issuer", "");
        if (label.contains(":")) {
            String[] parts = label.split(":", 2);
            if (a.issuer.isEmpty()) a.issuer = parts[0].trim();
            a.name = parts[1].trim();
        } else a.name = label;
        a.algo = q.getOrDefault("algorithm", "SHA1").toUpperCase();
        a.digits = Integer.parseInt(q.getOrDefault("digits", "6"));
        a.period = Integer.parseInt(q.getOrDefault("period", "30"));
        a.counter = Long.parseLong(q.getOrDefault("counter", "0"));
        if (a.secret.isEmpty()) throw new Exception("no secret");
        return a;
    }
    // Google Authenticator migration: protobuf MigrationPayload
    static List<Account> parseMigration(String uri) throws Exception {
        Map<String, String> q = query(new URI(uri).getRawQuery());
        String data = q.get("data");
        if (data == null) throw new Exception("no data");
        byte[] raw = Base64.decode(data, Base64.DEFAULT);
        List<Account> out = new ArrayList<>();
        Proto p = new Proto(raw);
        while (p.hasNext()) {
            int[] tag = p.tag();
            if (tag[0] == 1 && tag[1] == 2) out.add(parseOtpParams(p.bytes()));
            else p.skip(tag[1]);
        }
        if (out.isEmpty()) throw new Exception("empty");
        return out;
    }
    static Account parseOtpParams(byte[] raw) throws Exception {
        Account a = new Account();
        Proto p = new Proto(raw);
        while (p.hasNext()) {
            int[] tag = p.tag();
            switch (tag[0]) {
                case 1: a.secret = base32Encode(p.bytes()); break;
                case 2: a.name = new String(p.bytes(), StandardCharsets.UTF_8); break;
                case 3: a.issuer = new String(p.bytes(), StandardCharsets.UTF_8); break;
                case 4: { long v = p.varint(); a.algo = v == 2 ? "SHA256" : v == 3 ? "SHA512" : "SHA1"; break; }
                case 5: a.digits = p.varint() == 2 ? 8 : 6; break;
                case 6: a.type = p.varint() == 1 ? "hotp" : "totp"; break;
                case 7: a.counter = p.varint(); break;
                default: p.skip(tag[1]);
            }
        }
        return a;
    }
    static class Proto {
        final byte[] b; int pos = 0;
        Proto(byte[] b) { this.b = b; }
        boolean hasNext() { return pos < b.length; }
        long varint() { long r = 0; int s = 0; while (true) { int x = b[pos++] & 0xFF; r |= (long) (x & 0x7F) << s; if ((x & 0x80) == 0) break; s += 7; } return r; }
        int[] tag() { long t = varint(); return new int[]{(int) (t >> 3), (int) (t & 7)}; }
        byte[] bytes() { int len = (int) varint(); byte[] r = Arrays.copyOfRange(b, pos, pos + len); pos += len; return r; }
        void skip(int wire) { if (wire == 0) varint(); else if (wire == 2) { int len = (int) varint(); pos += len; } else if (wire == 5) pos += 4; else if (wire == 1) pos += 8; }
    }

    // ---------- backup export / import ----------
    static final int REQ_EXPORT = 1, REQ_IMPORT = 2;
    String pendingExport = null;
    void showBackupMenu() {
        String[] items = {"导出备份文件（可设密码加密）", "从备份文件导入"};
        new AlertDialog.Builder(this).setTitle("备份 / 导入密钥").setItems(items, (d, w) -> {
            if (w == 0) askExportPassword(); else {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.setType("*/*"); i.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(i, REQ_IMPORT);
            }
        }).show();
    }
    void askExportPassword() {
        if (accounts.isEmpty()) { toast("还没有账号可备份"); return; }
        EditText e = input("备份密码（留空 = 明文 JSON，不推荐）", false);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(e);
        new AlertDialog.Builder(this).setTitle("导出备份").setView(box)
            .setMessage("备份含全部密钥，务必妥善保管。设密码则 AES 加密导出。")
            .setPositiveButton("导出", (d, w) -> {
                try {
                    JSONArray arr = new JSONArray();
                    for (Account a : accounts) arr.put(a.toJson());
                    JSONObject root = new JSONObject();
                    root.put("app", "auth2fa"); root.put("version", 1); root.put("accounts", arr);
                    String pw = e.getText().toString();
                    pendingExport = pw.isEmpty() ? root.toString(2) : encryptBackup(root.toString(), pw);
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.setType("application/json"); i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.putExtra(Intent.EXTRA_TITLE, "2fa-backup.json");
                    startActivityForResult(i, REQ_EXPORT);
                } catch (Exception ex) { toast("导出失败"); }
            }).setNegativeButton("取消", null).show();
    }
    static SecretKey deriveKey(String pw, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(pw.toCharArray(), salt, 120000, 256);
        return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(), "AES");
    }
    static String encryptBackup(String plain, String pw) throws Exception {
        byte[] salt = new byte[16]; new SecureRandom().nextBytes(salt);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, deriveKey(pw, salt));
        JSONObject o = new JSONObject();
        o.put("app", "auth2fa"); o.put("encrypted", true);
        o.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
        o.put("iv", Base64.encodeToString(c.getIV(), Base64.NO_WRAP));
        o.put("data", Base64.encodeToString(c.doFinal(plain.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP));
        return o.toString(2);
    }
    static String decryptBackup(JSONObject o, String pw) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, deriveKey(pw, Base64.decode(o.getString("salt"), Base64.NO_WRAP)),
            new GCMParameterSpec(128, Base64.decode(o.getString("iv"), Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(o.getString("data"), Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }
    void importBackupText(String text) {
        try {
            JSONObject root = new JSONObject(text);
            if (root.optBoolean("encrypted")) {
                EditText e = input("备份密码", false);
                e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                LinearLayout box = new LinearLayout(this); box.setPadding(dp(20), dp(8), dp(20), 0); box.addView(e);
                new AlertDialog.Builder(this).setTitle("输入备份密码").setView(box)
                    .setPositiveButton("导入", (d, w) -> {
                        try { importBackupText(decryptBackup(root, e.getText().toString())); }
                        catch (Exception ex) { toast("密码不对或文件损坏"); }
                    }).setNegativeButton("取消", null).show();
                return;
            }
            JSONArray arr = root.getJSONArray("accounts");
            int added = 0;
            for (int i = 0; i < arr.length(); i++) {
                Account a = Account.fromJson(arr.getJSONObject(i));
                boolean dup = false;
                for (Account x : accounts) if (x.secret.equals(a.secret) && x.label().equals(a.label())) dup = true;
                if (!dup && !a.secret.isEmpty()) { accounts.add(a); added++; }
            }
            save(); render(); toast("导入 " + added + " 个账号");
        } catch (Exception ex) { toast("备份文件格式不对"); }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SCAN) {
            if (res == RESULT_OK && data != null && data.getStringExtra("qr") != null)
                importQrText(data.getStringExtra("qr").trim());
            return;
        }
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (req == REQ_EXPORT && pendingExport != null) {
                OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(pendingExport.getBytes(StandardCharsets.UTF_8)); os.close();
                pendingExport = null; toast("备份已导出");
            } else if (req == REQ_IMPORT) {
                InputStream is = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                is.close();
                importBackupText(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (Exception e) { toast("文件操作失败"); }
    }
}
