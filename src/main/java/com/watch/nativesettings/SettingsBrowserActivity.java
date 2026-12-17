package com.watch.nativesettings;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** 列出 com.android.settings 里的全部活动，点一条就尝试启动。 */
public class SettingsBrowserActivity extends Activity {

    @Override
    protected void onStart() {
        super.onStart();
        MenuActivity.sVisible++;
        MenuActivity.sLastSelfOnStart = System.currentTimeMillis();
    }

    @Override
    protected void onStop() {
        super.onStop();
        MenuActivity.sVisible--;
    }
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);

        // v6.13：换成全 App 统一的标题栏（← 返回 + 标题 + ⓘ 教程）
        View oldTitle = findViewById(R.id.browser_title);
        LinearLayout root = (LinearLayout) oldTitle.getParent();
        root.removeView(oldTitle);
        Ui.titleBar(this, root, getString(R.string.browser_title), getString(R.string.help_browser));

        ListView list = (ListView) findViewById(R.id.list);
        TextView sub = (TextView) findViewById(R.id.browser_sub);

        final List<ActivityInfo> items = new ArrayList<ActivityInfo>();
        PackageManager pm = getPackageManager();
        try {
            PackageInfo pi = pm.getPackageInfo(Launcher.SETTINGS_PKG,
                    PackageManager.GET_ACTIVITIES | PackageManager.MATCH_DISABLED_COMPONENTS);
            if (pi.activities != null) {
                Collections.addAll(items, pi.activities);
            }
        } catch (PackageManager.NameNotFoundException e) {
            Toast.makeText(this, "包不存在：" + Launcher.SETTINGS_PKG, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        Collections.sort(items, new Comparator<ActivityInfo>() {
            @Override
            public int compare(ActivityInfo a, ActivityInfo b) {
                return a.name.compareTo(b.name);
            }
        });

        sub.setText(getString(R.string.browser_count, items.size()));

        final ArrayAdapter<ActivityInfo> adapter =
                new ArrayAdapter<ActivityInfo>(this, android.R.layout.simple_list_item_2, items) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        View v = convertView;
                        if (v == null) {
                            v = getLayoutInflater().inflate(
                                    android.R.layout.simple_list_item_2, parent, false);
                        }
                        ActivityInfo info = getItem(position);
                        TextView line1 = (TextView) v.findViewById(android.R.id.text1);
                        TextView line2 = (TextView) v.findViewById(android.R.id.text2);
                        String shortName = info.name;
                        int cut = shortName.lastIndexOf('$');
                        if (cut < 0) {
                            cut = shortName.lastIndexOf('.');
                        }
                        if (cut >= 0 && cut + 1 < shortName.length()) {
                            shortName = shortName.substring(cut + 1);
                        }
                        line1.setText(info.exported ? shortName : shortName + "（受限）");
                        line2.setText(info.name);
                        line2.setTextSize(10f);
                        return v;
                    }
                };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                ActivityInfo info = adapter.getItem(position);
                String error = Launcher.start(SettingsBrowserActivity.this, info.name);
                if (error == null) {
                    finish();
                } else {
                    Toast.makeText(SettingsBrowserActivity.this, error, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }
}
