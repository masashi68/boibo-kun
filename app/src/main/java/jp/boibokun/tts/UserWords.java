package jp.boibokun.tts;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 利用者が登録した言葉と読みの一覧。アプリの保存領域のファイルに置くので、
 * アプリを更新しても残る。1行に1語、タブ区切りで、壊れた行は読み飛ばす。
 * 書くときは別のファイルに書き終えてから置き換え、途中で止まっても
 * 前の一覧が残るようにする。Android の機能は使わない。
 */
final class UserWords {
    static final class Word {
        final String surface;
        /** カタカナの読み（YomiKana.error が null になるもの）。 */
        final String kana;
        /** 何拍目の後で下がるか。0 は下がらない。 */
        final int accent;
        /** ほかの言葉より強く優先するか。 */
        final boolean strong;

        Word(String surface, String kana, int accent, boolean strong) {
            this.surface = surface;
            this.kana = kana;
            this.accent = accent;
            this.strong = strong;
        }
    }

    private static final String HEADER = "# boibo-kun user words v1";
    private final File file;
    private final List<Word> words = new ArrayList<>();

    UserWords(File file) {
        this.file = file;
        load();
    }

    private void load() {
        if (!file.exists()) return;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                Word w = parse(line);
                if (w != null && indexOf(w.surface) < 0) words.add(w);
            }
        } catch (IOException e) {
            // 読めた所までを使う
        }
    }

    /** 1行を読む。壊れている行・今の決まりに合わない行は null。 */
    private static Word parse(String line) {
        if (line.isEmpty() || line.charAt(0) == '#') return null;
        String[] f = line.split("\t", -1);
        if (f.length < 4) return null;
        try {
            int accent = Integer.parseInt(f[2]);
            if (YomiKana.surfaceError(f[0]) != null || YomiKana.error(f[1]) != null
                    || accent < 0 || accent > YomiKana.moras(f[1]).size()) return null;
            return new Word(f[0], f[1], accent, f[3].equals("1"));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 新しく登録したものから順の一覧。 */
    synchronized List<Word> list() {
        List<Word> copy = new ArrayList<>(words);
        Collections.reverse(copy);
        return copy;
    }

    /** 大文字・小文字と全角・半角の違いを無視して探す。無ければ null。 */
    synchronized Word find(String surface) {
        int i = indexOf(surface);
        return i < 0 ? null : words.get(i);
    }

    private int indexOf(String surface) {
        String key = WordFinder.fold(surface);
        for (int i = 0; i < words.size(); i++) {
            if (WordFinder.fold(words.get(i).surface).equals(key)) return i;
        }
        return -1;
    }

    /**
     * 登録する。同じ言葉があれば置き換える。
     *
     * @param before 直す前の言葉（新しく登録するなら null）
     */
    synchronized void put(String before, Word word) throws IOException {
        List<Word> next = new ArrayList<>(words);
        int at = before == null ? -1 : indexOf(before);
        int same = indexOf(word.surface);
        if (at >= 0) {
            next.set(at, word);
            if (same >= 0 && same != at) next.remove(same);
        } else if (same >= 0) {
            next.set(same, word);
        } else {
            next.add(word);
        }
        replace(next);
    }

    synchronized void remove(String surface) throws IOException {
        int at = indexOf(surface);
        if (at < 0) return;
        List<Word> next = new ArrayList<>(words);
        next.remove(at);
        replace(next);
    }

    /** ファイルに書けたときだけ、手元の一覧も変える。 */
    private void replace(List<Word> next) throws IOException {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        for (Word w : next) {
            sb.append(w.surface).append('\t').append(w.kana).append('\t')
                    .append(w.accent).append('\t').append(w.strong ? '1' : '0').append('\n');
        }
        File dir = file.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdirs: " + dir);
        File tmp = new File(dir, file.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(file)) throw new IOException("rename: " + file);
        words.clear();
        words.addAll(next);
    }
}
