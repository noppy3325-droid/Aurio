# Aurio v2.0.0 最終監査の修正報告

対象は `main` の監査基準コミット `857a33d` に対するローカル差分。アプリは `2.0.0`（versionCode 45）。2026年12月1日の監査で挙がった11件に手を入れた。**安定版への昇格は保留。** 端末での編集・復旧・更新と実機の音声出力を確認できていない。

## A1　同期歌詞の本文編集

重大度は高。修正前は一括編集の適用時に時刻のない本文から歌詞データを組み直し、監査の2行例では1文字変えるだけで時刻が2件から0件になった。

本文と時刻を分け、歌詞の前後関係と位置が一致する行に時刻を残す。一行の誤字訂正や位置が特定できる挿入・削除は対応済み。繰り返し行の削除や並べ替えなど、対応が曖昧な変更では時刻を推測せず、維持・未設定・消失の件数を適用前に出す。同期の解除は別の確認を通す。保存内容をDBから読み戻して照合してから、保存済みの下書きを削除する。LRCの `offset` は既存仕様どおり時刻に反映する。 [LyricsTextEdit.kt](core/src/main/kotlin/jp/noppy/lumamusic/core/LyricsTextEdit.kt#L5) · [LyricsStudio.kt](app/src/main/java/jp/noppy/lumamusic/ui/LyricsStudio.kt#L77)

JVMで誤字訂正、ヘッダーと時刻のLRC再読込、行の挿入・削除、重複行、並べ替え、同期解除を検査した。実際の画面での確認取消、保存失敗、再生表示、位置が曖昧な複数行編集の使い勝手は未検証。

## A2　タグ編集の復旧

重大度は高。修正前は復旧コピーの存在だけで再編集を拒否していた。

操作ID、対象URI、原本と編集済みファイルのSHA-256、書き戻し開始状態をアプリ内に記録する。現在のファイルが原本または編集済みファイルと一致する場合は再読込してライブラリを更新し、編集を再開できる。両方と異なる場合は自動採用せず、検証済みの復旧コピーがあるときに限って、現在の内容をアプリ内に退避する復元操作を案内する。従来の復旧コピーは、現在の原本と内容が一致し音声を読み取れる場合に整合性を確認できる。タグの検証と圧縮音声パケットの照合は書き戻し前に行う。 [TagStudioStore.kt](app/src/main/java/jp/noppy/lumamusic/data/TagStudioStore.kt#L132) · [TagStudio.kt](app/src/main/java/jp/noppy/lumamusic/ui/TagStudio.kt)

編集済みファイルの配置後、DB更新前に中断を注入するAndroidテストを追加した。端末上の実行は未確認。書き込み中の強制終了、権限取消、容量不足、復旧後の履歴・アートワーク再表示の組み合わせも未確認。原本が読み出せず現在の内容を保護できない場合は復元を止める。明示復元時に退避した内容をアプリから取り出す操作は未実装。

## A3　複数時刻付きLRC

重大度は中。監査の入力は1秒、10秒、5秒の順で展開され、時刻の逆転として保存できなかった。

読み込み時に展開した時刻付き行を安定ソートする。同時刻は入力順を維持し、時刻のない行や不正な時刻を含む行の本文も保持する。手動の時刻編集では既存の順序チェックを使う。 [LyricsDraft.kt](core/src/main/kotlin/jp/noppy/lumamusic/core/LyricsDraft.kt#L50)

JVMで1秒・5秒・10秒の順序、同時刻、ミリ秒とオフセット、BOM、CRLF、時刻の入力エラーを検査した。再生とシークによる行の切り替えは未検証。

## A4　LRCの置換と復旧

重大度は中。修正前は旧ファイルの復元に失敗しても復旧情報を保存しなかった。

隣接LRCを置き換える前に、同意時のSHA-256と原本を照合する。新規ファイルをUTF-8で保存し、読み戻したバイトを検証してから旧ファイルを退避する。出力先ごとのジャーナルに段階、名前、ハッシュ、取得できたURIを残す。再試行ではDBとファイル双方が新版に一致するかを確かめる。DBが反映されていなければ、検証済みの旧ファイルを復元する。外部変更や復元失敗で処理を止めた場合は復旧記録を残す。 [LibraryRepository.kt](app/src/main/java/jp/noppy/lumamusic/data/LibraryRepository.kt#L391)

新ファイル配置後に中断し、再試行を2回行って元のLRCが読み戻せるかを確認するAndroidテストを追加した。端末上の実行は未確認。DocumentProvider自体による改名拒否や途中の権限取消は未検証。外部プロバイダーに対し、検証と改名を原子的に実行できる保証はない。

## A5　読込エラーと再生サービスの接続

重大度は低。修正前は読込エラーを保存失敗と表示し、未接続をキュー内と扱っていた。

日英で読込失敗、アクセス不足、未対応、保存失敗、復旧待ちを使い分ける。再生キューは競合あり・なし・不明の3状態とし、接続が不明な間は書き戻しを保留する。書き込み直前にも再確認し、未接続時には再照会できる。 [TagStudio.kt](app/src/main/java/jp/noppy/lumamusic/ui/TagStudio.kt#L93) · [PlaybackController.kt](app/src/main/java/jp/noppy/lumamusic/playback/PlaybackController.kt#L132)

端末での読込不能、連続タップ、キュー競合、切断・再接続の表示と操作は未検証。

## U1　狭い画面での同期歌詞編集

重大度は中。通常画面のほか、利用可能な高さ525dp未満または文字倍率1.5以上では、補助操作を「編集メニュー」に置く。タイミング画面では対象行をスクロール位置に合わせ、「今！」と簡易再生操作を同じ段に置く。 [LyricsStudio.kt](app/src/main/java/jp/noppy/lumamusic/ui/LyricsStudio.kt#L170)

横向き、大きな文字、320dp幅、IMEとTalkBackでの実画面は未検証。今回の候補を撮影したスクリーンショットや動画は得られていない。

## U2　編集セッションとファイル選択

重大度は中。修正前は画面を作り直すと未保存の状態とエクスポート予定の本文が消える経路があった。

アプリ内のファイルに対象曲・UUID、歌詞、選択位置、タグ、画像URI、ファイル選択の種類とエクスポート時点の本文を保存する。ファイル選択前に書き込み、復帰時は同じセッションと操作を照合する。保護領域に編集データを保存するため、Bundleに歌詞全文や画像を入れない。画像の権限が維持できない場合は選び直す。既存の明示保存済み歌詞下書きとDBのスキーマを使い続ける。 [StudioSessions.kt](app/src/main/java/jp/noppy/lumamusic/data/StudioSessions.kt#L33) · [LumaViewModel.kt](app/src/main/java/jp/noppy/lumamusic/ui/LumaViewModel.kt)

別セッションインスタンスでの復元、別の曲への適用拒否、明示終了後の削除を確認するAndroidテストを追加した。システムのファイル選択中にプロセスを終了して結果を受け取るテストは未実施。入力からアプリ内ファイルへの書き込み完了までに強制終了した場合、最後の入力を失う可能性がある。

## U3　ジャケット編集の入口

重大度は中。音符の画像だけだった入口に「ジャケットを追加」または「ジャケットを変更」のボタンを付けた。ジャケットがあるときは、メニューから削除を選べる。操作名は日英の文字列リソースに置き、テキスト付きボタンのセマンティクスを使う。 [TagStudio.kt](app/src/main/java/jp/noppy/lumamusic/ui/TagStudio.kt#L209)

既存テストは4形式でJPEGの差し替えと削除を検査する。今回の候補での実行、画像選択のキャンセル、TalkBackでの読み上げは未確認。

## P1　タグ保存のI/Oとロック

重大度は中。候補作成、タグと音声の検証は曲単位の編集ロックで処理する。原本の一時コピーを検証後に復旧用ファイルへ昇格させることで、書き戻し用の全体ロック内で原本をもう一度コピーする経路を削除した。原本の再照合、書き戻し、DB更新はスキャンとの排他を維持する。 [TagStudioStore.kt](app/src/main/java/jp/noppy/lumamusic/data/TagStudioStore.kt#L88) · [LibraryRepository.kt](app/src/main/java/jp/noppy/lumamusic/data/LibraryRepository.kt#L334)

コード上で一時ファイルの全体コピー1回を削減した。小さなMP3・大きなFLACの処理時間、ロック保持時間、別フォルダーの待機時間、最大使用容量は前後とも未計測。

## P2　再生状態の保存とサービス終了

重大度は中。終了処理の `runBlocking` を外し、アプリが所有する書き込みキューでDataStore更新を順序付けた。連続する通常要求は未処理の最新状態にまとめる。更新前の確認要求とサービス再生成時の読み込みは先行書き込みを待つ。Media3の解放はサービスのスレッドで行う。 [PlaybackCheckpoints.kt](app/src/main/java/jp/noppy/lumamusic/playback/PlaybackCheckpoints.kt#L12) · [PlaybackService.kt](app/src/main/java/jp/noppy/lumamusic/playback/PlaybackService.kt#L499)

JVMで最初の書き込みを止めた状態から次の保存を登録でき、復元用の待機要求が先行書き込みを追い越さないことを確認する。実機のサービス終了時間、強制終了前の未保存区間、バックグラウンドの通知・イヤホン操作は未計測・未検証。

## P3　一時停止中のポーリング

重大度は低。修正前は約350msごとに再生状態全体を生成していた。修正後は `isPlaying` で位置更新Jobを開始・停止し、周期処理は位置だけ更新する。キュー、モード、メタデータ、停止中のシークはMedia3のイベントから更新する。「今！」はタップしたときにコントローラーから位置を取得する。 [PlaybackController.kt](app/src/main/java/jp/noppy/lumamusic/playback/PlaybackController.kt)

コード上は停止中の周期処理が0回。バッファリング、再接続、一時停止中の実際のシーク、画面ごとの進捗、CPUと電池消費は未計測・未検証。

## 変更ファイルと配布の扱い

- 歌詞の編集・表示経路は `LyricsDraft.kt`、`LyricsTextEdit.kt`、`LyricsStudio.kt`。タグ、復旧、ローカル保存は `TagStudioStore.kt`、`LibraryRepository.kt`、`StudioJournal.kt`、`StudioSessions.kt`、`TagStudio.kt`。
- 編集画面を再起動後に開くため、`LumaViewModel.kt`、`LumaApp.kt` とホーム・ライブラリ・再生画面からの編集入口を変更した。文言は日英の `strings.xml`。再生は `PlaybackController.kt`、`PlaybackCheckpoints.kt`、`PlaybackService.kt`。
- テストは `LyricsDraftTest.kt`、`TagStudioDeviceTest.kt`、`PlaybackCheckpointsTest.kt`。配布用のバージョン番号、公式署名の候補、公開済みリリースの可否は別途判断する。

## 検証結果

| 項目 | 実施環境と結果 |
| --- | --- |
| R-T01・T05〜T06 | Gradle 9.8.2のオフライン実行でビルド成功。JVMテストは139件成功、失敗・エラー・スキップは各0件。Release Lintは解析を再実行し、エラー0件、警告85件。監査時の68件から増えた17件は `UseKtx` 16件と、空き容量判定に対する `UsableSpace` 1件。空き容量は事前判定に使用し、実際の書き込み失敗は復旧処理で扱う。 |
| A1-T01〜T06・T08、A3-T01〜T06 | JVM側で確認。時刻・本文・ヘッダーのLRC再読込と差分判定を検査した。画面からのキャンセル、DB書き込みエラー、再生表示を含む条件は未実施。監査時の実測はA1で2件から0件、A3で `[1000, 10000, 5000]`。今回の着手時ログには、新しいA1のテストを修正前にコンパイルできなかった結果も残している。 |
| A2-T03・T10、A4-T05・T08、U2-T03〜T06・T08 | 中断後の再編集、LRC再試行、セッションストアの再読込を試すAndroidテストを追加。試験用端末での実行はBLOCKED。OSによるプロセス終了、システムのファイル選択、他アプリによる変更を含む条件の合格証拠は未取得。 |
| P2-T01・T03・T04 | JVMの保存キューを遅延させ、受付が先行ディスク処理を同期的に待たないことと、後続保存・復元用の待機要求の順序を検査した。サービスを実際に停止・再起動する試験、終了時間の実測は未実施。 |
| 端末での共通回帰試験 R-T09〜T23、A5、U1、U3 | BLOCKED。Android API 37の隔離AVDはADBで使えるようになる前に終了した。Xiaomi 14Tには既存のAurio 1.9.5（44）があり、別パッケージ `jp.noppy.lumamusic.audit` の候補（2.0.0／45）を作ってインストールしたが、Androidが `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user` を返した。今回のAPKでの画面、実操作、上書き更新、USB、Bluetooth、TalkBackは未検証。 |
| P1-T01・T02、P3-T06、R-T23 | NOT RUN。同一端末・同一音源・同一条件による性能比較は未実施。CPU、電池消費、処理時間の改善率は算出していない。 |
| R-T06〜T08 | Debug APKとAndroidTest APKを生成した。Build Toolsでデバッグ署名の検証と、アプリ側のパッケージ名・2.0.0（45）・minSdk 29・4 ABIを確認した。公式署名付きの配布用候補を作成していないため、公式署名と更新マニフェストを前提とする `scripts/Test-ReleaseApk.ps1` は今回のAPKには適用していない。製品コードの差分は `git diff --check` で確認した。 |

安定版の再判定には、A1の画面からの誤字訂正と再生表示、A2・A4の故障注入を含む復旧、署名付き候補での上書き更新とデータ確認、実機の主要機能を同じ候補で検証する必要がある。今回の変更はローカルにあり、配布済みのタグと公開リリースに変更はない。

検証証拠は `release/verification/v2.0.0-audit/` に保存した。[ビルドログ](release/verification/v2.0.0-audit/build.log) · [Lint](release/verification/v2.0.0-audit/lint-release.txt) · [JUnit XML](release/verification/v2.0.0-audit/junit/) · [コード差分](release/verification/v2.0.0-audit/changes.patch) · [端末のインストール結果](release/verification/v2.0.0-audit/device-install.log)

通常の開発用APKと、普段のAurioと共存できる別パッケージのAPKを保存した。Xiaomi 14Tでインストールを試した別パッケージAPKのSHA-256は `78c2b8182ffbc9a6f35ccf1ca2c050930b0d503b578f688fea36f64f6759ffee`。 [別パッケージの検証用APK](release/verification/v2.0.0-audit/Aurio-isolated-debug.apk) · [全APKのSHA-256](release/verification/v2.0.0-audit/SHA256SUMS.txt)
