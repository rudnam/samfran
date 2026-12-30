package com.rudnam.samfran.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.rudnam.samfran.core.data.Outcome
import java.util.Locale

/**
 * The server's messages (refusals) are written in English. In Japanese, the
 * known ones are translated, as the website does (serverText in
 * web/src/i18n.tsx; this table is jaServer in web/src/locales/ja.ts, and
 * ServerTextTest keeps the two the same). A pattern's {name} matches
 * anything, and {msg} is itself translated. English ones start with a
 * capital, as sentences.
 */
object ServerText {
    fun translate(message: String, locale: Locale): String {
        if (locale.language != "ja") return message.replaceFirstChar { it.titlecase(locale) }
        JA[message]?.let { return it }
        for (p in patterns) {
            val m = p.regex.matchEntire(message) ?: continue
            return Regex("\\{(\\w+)\\}").replace(p.translated) { r ->
                val name = r.groupValues[1]
                val value = m.groupValues.getOrElse(p.names.indexOf(name) + 1) { "" }
                if (name == "msg") translate(value, locale) else value
            }
        }
        return message
    }

    private class Pattern(val regex: Regex, val names: List<String>, val translated: String)

    private val patterns: List<Pattern> by lazy {
        JA.filterKeys { '{' in it }.map { (en, ja) ->
            val names = mutableListOf<String>()
            val source = en.split(Regex("(?=\\{\\w+\\})|(?<=\\})")).joinToString("") { part ->
                if (Regex("^\\{\\w+\\}$").matches(part)) {
                    names += part.drop(1).dropLast(1)
                    "(.+?)"
                } else {
                    Regex.escape(part)
                }
            }
            Pattern(Regex(source), names, ja)
        }
    }

    internal val JA: Map<String, String> = mapOf(
        "sign in required" to "ログインしてください",
        "session expired; sign in again" to "セッションの有効期限が切れました。もう一度ログインしてください",
        "too many attempts; wait a minute and try again" to "試行回数が多すぎます。1分ほど待ってからもう一度お試しください",
        "enter a valid email address" to "有効なメールアドレスを入力してください",
        "sign-up is closed on this server" to "このサーバーでは新規登録を受け付けていません",
        "password must be {min} to {max} characters" to "パスワードは{min}〜{max}文字にしてください",
        "an account with this email already exists" to "このメールアドレスのアカウントはすでにあります",
        "email or password is incorrect" to "メールアドレスまたはパスワードが正しくありません",
        "a name must be at most {max} characters" to "名前は{max}文字以内にしてください",
        "this email already has an account of its own" to "このメールアドレスはすでに別のアカウントで使われています",
        "this email is already invited by someone else" to "このメールアドレスはすでにほかの人から招待されています",
        "unlock every app on both phones before turning off locked apps" to "ロック中のアプリをオフにするには、先にふたりのスマホのアプリをすべてロック解除してください",
        "no such invitation" to "招待が見つかりません",
        "no such place" to "場所が見つかりません",
        "no such comment" to "コメントが見つかりません",
        "a comment must be 1 to {max} characters" to "コメントは1〜{max}文字にしてください",
        "mark it as been before commenting" to "コメントするには、先に行ったことにしてください",
        "no such visit" to "訪問の記録が見つかりません",
        "a name must be 1 to {max} characters" to "名前は1〜{max}文字にしてください",
        "an area must be at most {max} characters" to "エリアは{max}文字以内にしてください",
        "a cuisine must be at most {max} characters" to "種類は{max}文字以内にしてください",
        "a category must be one of {list}" to "カテゴリが正しくありません",
        "notes must be at most {max} characters" to "メモは{max}文字以内にしてください",
        "a map link must be a web address starting with https://" to "地図のリンクは https:// で始まるアドレスにしてください",
        "enter the date you went, no later than today" to "行った日付（今日まで）を入力してください",
        "a visit's note must be at most {max} characters" to "訪問のメモは{max}文字以内にしてください",
        "a rating must be 1 to 5 stars" to "評価は星1〜5つにしてください",
        "that isn't a Google Maps link" to "Googleマップのリンクではありません",
        "reading photos isn't set up on this server; enter the shifts by hand" to "このサーバーでは写真の読み込みが設定されていません。手で入力してください",
        "first set the name as it's printed on the sheet" to "先に勤務表に書かれている名前を設定してください",
        "send a photo of the sheet (JPEG, PNG or WebP, up to 8 MB)" to "勤務表の写真（JPEG・PNG・WebP、8MBまで）を送ってください",
        "the photo couldn't be read; try a clearer one, or enter the shifts by hand" to "写真を読めませんでした。もっと鮮明な写真を使うか、手で入力してください",
        "the photo couldn't be read just now; try again, or enter the shifts by hand" to "今は写真を読めませんでした。もう一度試すか、手で入力してください",
        "couldn't find {name} on the sheet; check the name in settings" to "勤務表に{name}が見つかりませんでした。設定の名前を確認してください",
        "couldn't tell which month the sheet is for" to "何月の勤務表か分かりませんでした",
        "a photo is already being read; wait for it to finish" to "写真を読み込み中です。終わるまでお待ちください",
        "that photo isn't being read any more; send it again" to "写真の読み取りが終了しました。もう一度送ってください",
        "a closing day must be from 1 to 31 (31 is the last day of any month)" to "締め日は1〜31で指定してください（31は月末です）",
        "at most 10 closing days" to "締め日は10日までです",
        "buzz must be gentle, strong or strongest" to "振動は弱め・強め・最強のどれかにしてください",
        "a stop can be for Early, Middle, Late or Night shifts" to "駅・バス停に結びつけられるのは早番・中番・遅番・夜勤です",
        "you can keep up to 10 stops" to "駅・バス停は10か所まで登録できます",
        "choose a stop first" to "先に駅・バス停を選んでください",
        "no such stop" to "その駅・バス停はありません",
        "month must be YYYY-MM" to "月は YYYY-MM の形式で指定してください",
        "every day must be in {month}" to "すべての日付を{month}の中にしてください",
        "a shift code must be at most {max} characters" to "シフト記号は{max}文字以内にしてください",
        "a name must be at most 40 characters, and the name on the sheet 80" to "名前は40文字以内、勤務表上の名前は80文字以内にしてください",
        "each shift letter needs a length of more than 0 and at most 24 hours" to "シフトの英字ごとに、0より長く24時間以内の長さを指定してください",
        "unknown time zone" to "不明なタイムゾーンです",
        "choose where the stop is" to "駅・バス停の場所を選んでください",
        "a stop's name must be at most 80 characters" to "駅・バス停の名前は80文字以内にしてください",
        "ring between 200 m and 5 km before the stop" to "200m〜5km手前に設定してください",
        "not found" to "見つかりません",
        "that sign-in took too long; try again" to "ログインに時間がかかりすぎました。もう一度お試しください",
        "the demo can't do this; create an account to use it" to "デモではこの操作はできません。使うにはアカウントを作成してください",
        "the email could not be sent; try again in a few minutes" to "メールを送信できませんでした。数分後にお試しください",
        "the password is incorrect" to "パスワードが違います",
        "this link has expired or was already used; ask for a new one" to "このリンクは期限切れか、すでに使われています。新しいリンクを依頼してください",
        "this server doesn't send email" to "このサーバーはメールを送信しません",
        "type your email address to confirm" to "確認のためメールアドレスを入力してください",
        "your email is already confirmed" to "メールアドレスはすでに確認済みです",
        "the place search isn’t answering; try again in a moment" to "場所の検索が応答しません。少し待ってからもう一度お試しください",
        "the stop search isn’t answering; try again in a moment" to "駅・バス停の検索が応答しません。少し待ってからもう一度お試しください",
        "kind must be bus or train" to "種類はバスか電車にしてください",
        "a push token is needed" to "プッシュ通知のトークンが必要です",
        "an app's package name is needed, like com.example.app" to "アプリのパッケージ名が必要です（例: com.example.app）",
        "an app's name must be at most {max} characters" to "アプリ名は{max}文字以内にしてください",
        "invite your partner first: they're the one to ask" to "先にパートナーを招待してください。許可をもらう相手です",
        "you can lock up to {max} apps" to "ロックできるアプリは{max}個までです",
        "that app is locked already" to "そのアプリはすでにロックされています",
        "minutes must be from 1 to {max}" to "時間は1〜{max}分にしてください",
        "a message must be at most {max} characters" to "メッセージは{max}文字以内にしてください",
        "kind must be open or remove" to "リクエストの種類が正しくありません",
        "no such locked app" to "そのロック中のアプリはありません",
        "no such request" to "そのリクエストはありません",
        "you can't answer your own request" to "自分のリクエストには答えられません",
        "this request has expired" to "このリクエストは期限切れです",
        "this request was already answered or cancelled" to "このリクエストはすでに回答済みか、取り消されています",
        "only the one who asked can take a request back" to "リクエストを取り消せるのは送った本人だけです",
        "no such photo" to "写真が見つかりません",
        "the photo is empty" to "写真が空です",
        "a photo must be at most {max} MB" to "写真は{max}MBまでです",
        "that kind of photo can't be shown; send a JPEG, PNG, WebP or AVIF" to "この種類の写真は表示できません。JPEG・PNG・WebP・AVIFを送ってください",
        "the photo didn't arrive whole; try again" to "写真が途中で途切れました。もう一度お試しください",
        "send the thumbnail before the photo" to "写真の前にサムネイルを送ってください",
        "no photo was sent" to "写真が送られていません",
        "send the photo as a multipart form" to "写真の送信形式が正しくありません",
        "a thumbnail must be at most {max} KB" to "サムネイルは{max}KBまでです",
        "the thumbnail must be a JPEG, PNG or WebP picture" to "サムネイルはJPEG・PNG・WebPの画像にしてください",
        "invalid meal reminder time" to "食事リマインダーの時刻が正しくありません",
        "a song must be at most {max} MB" to "曲は{max}MBまでです",
        "no song for that year" to "その年の曲はありません",
        "send an MP3, M4A, OGG, WAV or FLAC file" to "MP3・M4A・OGG・WAV・FLACのファイルを送ってください",
        "the song didn't arrive whole; try again" to "曲が途中で切れました。もう一度お試しください",
        "start must be seconds, or minutes:seconds" to "開始位置は秒数か「分:秒」で入力してください",
        "start must be within the first hour" to "開始位置は最初の1時間以内にしてください",
        "start_ms must be within the first hour" to "開始位置は最初の1時間以内にしてください",
        "no song was sent" to "曲が送られていません",
        "no such year" to "その年はありません",
        "position is out of range" to "位置が範囲外です",
        "that video isn't in the queue any more" to "その動画は「次に再生」から削除されました",
        "that isn't a YouTube video" to "YouTubeの動画ではありません",
        "nobody is watching just now" to "今は誰も見ていません",
        "why must be loading, ad or elsewhere" to "理由が正しくありません",
        "finding videos isn't set up" to "動画の検索は設定されていません",
        "a title is needed" to "タイトルが必要です",
        "couldn't find that video" to "その動画が見つかりませんでした",
        "the queue is full" to "「次に再生」がいっぱいです",
        "join first" to "先に参加してください",
        "the video changed" to "動画が切り替わりました",
        "a name must be at most 60 characters" to "名前は60文字以内にしてください",
        "you have {max} tokens already; remove one first" to "トークンはすでに{max}個あります。先に1つ削除してください",
        "no such token" to "そのトークンはありません",
        "you have {max} connections already; disconnect one in Us → Claude first" to "接続はすでに{max}件あります。先に「ふたり › Claude」で1つ解除してください",
    )
}

/** A server message in the app's language. */
@Composable
fun serverText(message: String): String = ServerText.translate(message, currentLocale)

/** What to say about a call that didn't work: the server's reason, or that it can't be reached. Null when it worked. */
@Composable
fun <T> Outcome<T>.problem(): String? = when (this) {
    is Outcome.Done -> null
    Outcome.Offline -> stringResource(R.string.offline)
    Outcome.SignedOut -> null
    is Outcome.Refused -> if (message.isEmpty()) stringResource(R.string.went_wrong) else serverText(message)
}
