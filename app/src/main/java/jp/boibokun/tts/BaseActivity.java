package jp.boibokun.tts;

import android.app.Activity;

/**
 * このアプリの設定画面の共通部分。画面が見えている間は、スイッチや文字に
 * 重ならないよう画面の端の丸（ReadingMark）をしまい、離れたら元の場所に戻す。
 */
abstract class BaseActivity extends Activity {
    /** 見えている画面の数。画面を移る間は、次が見えてから前が消える。 */
    private static int visible = 0;

    @Override
    protected void onStart() {
        super.onStart();
        if (visible++ == 0) SelectionReadService.setOwnScreenShown(true);
    }

    @Override
    protected void onStop() {
        if (--visible == 0) SelectionReadService.setOwnScreenShown(false);
        super.onStop();
    }
}
