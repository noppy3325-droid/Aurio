# Aurio v1.9.4 Soft Matte

比較元はv1.9.3の `0cf8f05` です。音量バーの表示設定は「設定」から「デザイン」を開いて変更します。初期値は表示です。楽曲の三点メニューでは「次に再生」が先頭にあり、再生中の曲の直後に追加します。

## 全画面再生への遷移

v1.9.3では、プレイヤーを表示した時点で `LiquidBackdropHost` が画面全体に暗色の背景を描きます。この時点でアートとアンビエント背景は展開途中の領域に収まっているため、その外側まで暗色に置き換わります。同じテスト用アートを使い、通常表示から25%展開したところで比較しました。 [修正前](../crafted-v1.9.3/after/rev4-player-frames/normal-open-25.png) · [修正後](after/light-normal-open-25.png)

プレイヤーのホスト背景を透明にして、展開中の領域外に元のページが見えるようにしました。展開面には既存のアート、アンビエント背景、画像読み込み時のフォールバックを使います。

## 変更ファイル

| ファイル | 変更理由 |
| --- | --- |
| `LumaGlassControls.kt`、`MiniPlayerMotion.kt`、`MiniPlayerRail.kt`、`LumaTheme.kt` | 下部の面・選択状態・文字とアイコン・進捗線の色をソフトマットに揃えました |
| `LiquidBackdrop.kt`、`LumaScreen.kt` | 全画面プレイヤーの背景色を指定できるようにし、ブラウズ画面の背景記録を必要とするシャッフルボタンの表示中に限りました |
| `PlayerSheet.kt`、`PlayerScreen.kt` | 展開面の初期色と遷移時の背景を調整し、音量バーを隠すと操作欄が詰まるようにしました |
| `HomeScreen.kt`、`LibraryScreen.kt` | 設定アイコンをライブラリのものに揃え、楽曲メニューから「次に再生」を見つけやすくしました |
| `SettingsRepository.kt`、`SettingsScreen.kt`、日英の `navigation_strings.xml` | 音量バーの表示設定と保存を追加しました |
| `MiniPlayerRailDeviceTest.kt`、`PlayerTransitionDeviceTest.kt`、`UiSmokeTest.kt` | 進捗線、遷移の背景とキャンセル、設定操作、楽曲メニューからのキュー追加を確認します |
| `app/build.gradle.kts`、`CHANGELOG.md` | v1.9.4（versionCode 43）の版番号と変更履歴を記録しました |

下部ナビ、ミニプレイヤー、選択インジケーターは、ガラスの描画品質にかかわらずソフトマットになります。ガラスの描画品質は、キューなどガラスを使う既存の面に適用されます。

## エミュレーターで確認した画面

| テーマ | 通常表示 | コンパクト表示 |
| --- | --- | --- |
| ライト | [通常](after/light-normal-open-0.png) | [コンパクト](after/light-compact-open-0.png) |
| ダーク | [通常](after/dark-normal-open-0.png) | [コンパクト](after/dark-compact-open-0.png) |

ホームとライブラリは同じスライダー型の設定アイコンを使います。 [ホーム](after/home.png) · [ライブラリ](after/library.png)

320dpの実画面で、楽曲・アルバム一覧のスクロールによる縮小、丸ボタンによるタブの再表示、ミニプレイヤーの上スワイプと閉じる操作を確認しました。 [曲一覧のコンパクト表示](after/library-compact.png) · [上スワイプの途中](after/library-swipe.png)

音量バーを隠すと、操作欄の間に短い余白を残し、ジャケットの領域を広げます。 [音量バーを表示](after/light-normal-close-100.png) · [音量バーを非表示](after/light-compact-close-100.png)

## 検証結果

| 検証 | 結果 |
| --- | --- |
| 単体テスト | 129件成功 |
| Android lint | エラー0、警告59 |
| 描画と遷移 | 通常／コンパクトとライト／ダークの4条件で途中フレームを取得。展開・収納と途中キャンセル、進捗線の端を確認 |
| 設定とキュー | 音量バーの表示設定を切り替えて保存する操作、ライブラリの三点メニューからのキュー追加を確認 |
| タブと再生順 | 複数タブのドラッグと横スワイプを確認。シャッフル中のキュー編集と10曲の一巡再生の個別テストに成功 |
| APK | `release/Aurio-1.9.4.apk`。v1.9.3と同じ署名、versionCode 43、minSdk 29、4 ABIを検証し、エミュレーターで上書きインストールに成功 |

ビルドと端末テストのログは `.tools/v194-*.log` に保存しています。最初の一括テストで失敗したシャッフルの一巡再生は、単独で再実行すると成功しました。短押しもAndroidの単発タップに切り替えた検査で、再生を開始しないことを確認しました。

Xiaomi 14Tの実機、USB-C・Bluetooth出力、全タブと全ジャケット条件の組み合わせは未検証です。途中フレームの検査は選んだ進捗位置で確認しています。
