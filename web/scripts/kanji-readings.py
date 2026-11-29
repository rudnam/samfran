#!/usr/bin/env python3
"""Makes web/src/features/restaurants/kanji/kanji-readings.txt, the readings the
Places search reads kanji by (kana.ts, and Android's Kana.kt), from KANJIDIC2:

    curl -LO http://www.edrdg.org/kanjidic/kanjidic2.xml.gz
    python3 web/scripts/kanji-readings.py kanjidic2.xml.gz > web/src/features/restaurants/kanji/kanji-readings.txt

One line per kanji (those of JIS X 0208, levels 1 and 2, which is nearly
every kanji in a name, and the jōyō and jinmeiyō ones): the kanji, then its readings in hiragana,
on'yomi first, then kun'yomi without okurigana, then nanori (readings in
names), each also voiced as in compounds (島 しま, じま) and cut short before
a small っ (一 いち, いっ: dropped, the search ignores っ). Then WORDS: words
read as a whole, not kanji by kanji (餃子 is ぎょうざ, but 子 is never ざ),
mostly food and places; the search tries them as well.
"""
import gzip
import sys
import xml.etree.ElementTree as ET

VOICED = dict(zip("かきくけこさしすせそたちつてとはひふへほ", "がぎぐげござじずぜぞだぢづでどばびぶべぼ"))
HALF = dict(zip("はひふへほ", "ぱぴぷぺぽ"))


WORDS = """
餃子 ぎょうざ
焼売 しゅうまい
蕎麦 そば
饂飩 うどん
天麩羅 てんぷら
珈琲 こーひー
麦酒 びーる
河豚 ふぐ
海老 えび
海苔 のり
雲丹 うに
秋刀魚 さんま
鰻 うなぎ
烏賊 いか
蛸 たこ
玉子 たまご
小豆 あずき
土産 みやげ
田舎 いなか
紅葉 もみじ こうよう
大和 やまと
飛鳥 あすか
明日香 あすか
日本 にほん にっぽん
東雲 しののめ
百舌鳥 もず
和泉 いずみ
相撲 すもう
神楽 かぐら
山車 だし
芝生 しばふ
清水 しみず きよみず
八百屋 やおや
果物 くだもの
今日 きょう
明日 あした
一寸 ちょっと
"""


def hiragana(s):
    return "".join(chr(ord(c) - 0x60) if "ァ" <= c <= "ヶ" else c for c in s)


def main(path):
    root = ET.parse(gzip.open(path)).getroot()
    print("# KANJIDIC2 (c) the Electronic Dictionary Research and Development Group, CC BY-SA 4.0:"
          " https://www.edrdg.org/edrdg/licence.html. Made by web/scripts/kanji-readings.py.")
    for ch in root.iter("character"):
        misc = ch.find("misc")
        jis = [c for c in ch.iter("cp_value") if c.get("cp_type") == "jis208"]
        if not jis and not misc.findtext("grade"):
            continue
        rm = ch.find("reading_meaning")
        if rm is None:
            continue
        base = []
        for group in rm.iter("rmgroup"):
            for r in group.iter("reading"):
                if r.get("r_type") in ("ja_on", "ja_kun"):
                    base.append(r.text)
        base += [n.text for n in rm.iter("nanori")]
        out = []

        def add(r):
            if r and r not in out:
                out.append(r)

        for r in base:
            r = hiragana(r.split(".")[0].strip("-"))
            add(r)
        for r in list(out):
            add(VOICED.get(r[0], "") + r[1:] if r[0] in VOICED else "")
            add(HALF.get(r[0], "") + r[1:] if r[0] in HALF else "")
            if len(r) > 1 and r[-1] in "つちくき":
                add(r[:-1])
        if out:
            print(ch.findtext("literal"), " ".join(out))
    for line in WORDS.strip().splitlines():
        print(line)


main(sys.argv[1])
