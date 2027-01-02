package jp.hiroshiba.voicevoxcore;
public class AudioQuery {
    /** 合成に渡った文（記法から作ったものは先頭に「記法:」）。 */
    public final String text;
    public AudioQuery(String text) { this.text = text; }
}
