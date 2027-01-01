package com.xuanshi.mtk.guard;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText(
                "玄石框架守护\n\n" +
                "这是一个 LibXposed 102 模块，必须由设备上已有的 LSPosed 加载。\n\n" +
                "首次使用：\n" +
                "1. 在 LSPosed 管理器中启用“玄石框架守护”。\n" +
                "2. 作用域会使用内置的静态列表：系统、设置。\n" +
                "3. 重启设备后生效。\n\n" +
                "注入功能：\n" +
                "• 允许 adb/shell 的 pm install 安装应用\n" +
                "• 阻止厂商管控自动清理/卸载应用\n" +
                "• 放行 USB、无线调试和开发者选项\n" +
                "• 在设置侧栏注入开发者选项入口\n\n" +
                "本模块不替代 LSPosed，也不在 Magisk 中直接执行 Java Hook。\n" +
                "卸载本 APK 或禁用模块后，相关注入立即失效。"
        );
        view.setTextSize(16);
        view.setGravity(Gravity.START);
        view.setPadding(56, 56, 56, 56);
        setContentView(view);
    }
}
