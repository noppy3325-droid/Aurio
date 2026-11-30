# Rev.4 ガラス描画の比較

Aurio v1.9.2（`140b6a8`）の描画を基準に、Kyant の標準レンズと FletchMcKee Liquid を比較した。試験アプリはメディアサービスを使わず、各方式で前景の寸法、背景、文字、スクロールとタブ操作を共通にした。

## 比較対象

| 方式 | 固定バージョン | 描画経路 |
|---|---|---|
| A · Aurio | `140b6a8` | 基準コミットの `LiquidBackdrop.kt` と `GlassOptics.kt` をそのままビルド。背景取り込みに Backdrop 2.0.1、自前の AGSL で屈折・反射・保護層を描画 |
| B · Kyant | `io.github.kyant0:backdrop:2.0.1`、タグ `2.0.1`（`65ab177`） | `layerBackdrop` で取り込み、`drawBackdrop` に公式の `blur` と `lens` を指定 |
| C · Liquid | `io.github.fletchmckee.liquid:liquid:1.1.1`、タグ `1.1.1`（`b6131f3`） | `liquefiable` で取り込み、`liquid` の `frost`、`refraction`、`curve`、`edge` を指定 |

両ライブラリは Apache License 2.0。Kyant 2.0.1 は Compose Multiplatform 1.12.0 と Shapes 1.2.1 を使う。Liquid 1.1.1 の公開版は Compose Multiplatform 1.10.0 を対象としており、比較アプリでは Android 側の Compose BOM を Aurio と同じ `2026.09.00` に揃えた。[Kyant のリリース](https://github.com/Kyant0/AndroidLiquidGlass/releases/tag/2.0.1) · [Kyant のライセンス](https://github.com/Kyant0/AndroidLiquidGlass/blob/2.0.1/LICENSE) · [Liquid のリリース](https://github.com/FletchMcKee/liquid/releases/tag/1.1.1) · [Liquid のライセンス](https://github.com/FletchMcKee/liquid/blob/1.1.1/LICENSE)

## 試験条件

Android エミュレーター `emulator-5556`（`sdk_gphone64_x86_64`、API 37）。表示は 540 × 1200 px、密度は 214 dpi。実機は未検証。

中央のカプセル、固定アートのミニプレイヤー、4タブと連続移動する選択レンズを重ねる。背景は格子、細線、固定色のアート、白、黒、黄・青・赤、スクロールできる曲一覧。前景と選択レンズは背景のキャプチャに含めず、同じ背景をそれぞれの座標で読む。比較では全方式の影を切り、保護層の初期値を OFF に揃えた。

格子で屈折を切り替える時は、ぼかし・反射・保護層を OFF にして曲面だけを見る。4タブのドラッグには同じ位置と所要時間のスワイプを送り、曲一覧では同じ縦スワイプを送る。選択レンズの移動は比較アプリに共通の処理を使用する。

## Android の対応範囲

| 方式 | Android 13 以上 | Android 12 / 12L | Android 10 / 11 |
|---|---|---|---|
| Aurio | ぼかしと AGSL | 軽量素材でぼかし | 無効素材 |
| Kyant | RuntimeShader の標準レンズ | ぼかし。標準レンズは無効 | 比較アプリでは無効素材 |
| Liquid | 屈折・ぼかし・反射 | 屈折は無効。ぼかしと代替の反射 | ライブラリは屈折・ぼかしを省く。比較アプリでは無効素材 |

API 37 以外の欄はコードと公式資料で確認した対応範囲。描画が動く境界は Android の `RenderEffect`（API 31）と `RuntimeShader`（API 33）。[Backdrop のコード](https://github.com/Kyant0/AndroidLiquidGlass/tree/2.0.1/backdrop) · [Liquid の Android 対応](https://github.com/FletchMcKee/liquid/blob/1.1.1/liquid/src/commonMain/kotlin/io/github/fletchmckee/liquid/Liquid.kt) · [Android AGSL](https://developer.android.com/develop/ui/views/graphics/agsl)

## ビルドと再現

比較アプリは `.tools/rev4-glass/lab` に置いた。Gradle 9.8.2、AGP 9.5.1、Kotlin 2.4.21 の `assembleDebug` が成功し、`lab/build/outputs/apk/debug/AurioGlassLab-debug.apk` をエミュレーターにインストールした。ビルドログは `.tools/rev4-glass/lab-final-build.log`。公式カタログは各リリースタグのソースを使い、ローカルの `gradle.properties` に Windows の日本語パス用の `android.overridePathCheck=true` を追加した。

両カタログをビルドして API 37 で起動した。画面上の項目名を読み取り、各カタログが表示されたことを確認した。 [Kyant Backdrop Catalog](glass-lab/kyant-official.png) · [FletchMcKee Liquid Demos](glass-lab/liquid-official.png)

| コマンド | 保存内容 |
|---|---|
| `& .tools/rev4-glass/capture.ps1 -Phase Catalogs` | 公式カタログの起動画像 |
| `& .tools/rev4-glass/live.ps1` | 稼働中の比較アプリで方式と背景を順に切り替え、画像、フレーム時間、メモリを保存 |

## 同じ背景での比較結果

格子では屈折 ON/OFF の差を、左上が (78, 553) の 384 × 94 px で調べた。いずれかの色成分が12以上変わったピクセルを集計した。中心の測定区画では3方式とも変化がなく、主な変化は縁に出た。Liquidでは外周の判定区画にも差が出た。

| 方式 | 縁 / 中央 / 外周判定区画の変化数 | 格子 ON/OFF | アートと曲一覧 |
|---|---:|---|---|
| Aurio | 3,891 / 0 / 0 | [ON](glass-lab/aurio-grid-on.png) · [OFF](glass-lab/aurio-grid-off.png) | [アート](glass-lab/aurio-art.png) · [曲一覧](glass-lab/aurio-list-scrolled.png) |
| Kyant | 3,283 / 0 / 0 | [ON](glass-lab/kyant-grid-on.png) · [OFF](glass-lab/kyant-grid-off.png) | [アート](glass-lab/kyant-art.png) · [曲一覧](glass-lab/kyant-list-scrolled.png) |
| Liquid | 3,529 / 0 / 256 | [ON](glass-lab/liquid-grid-on.png) · [OFF](glass-lab/liquid-grid-off.png) | [アート](glass-lab/liquid-art.png) · [曲一覧](glass-lab/liquid-list-scrolled.png) |

| 方式 | 測定フレーム数 | P50 | P95 | 遅延フレーム | PSS |
|---|---:|---:|---:|---:|---:|
| Aurio | 27 | 300 ms | 3,450 ms | 100% | 57,394 KB |
| Kyant | 30 | 300 ms | 750 ms | 100% | 64,302 KB |
| Liquid | 23 | 450 ms | 600 ms | 100% | 63,565 KB |

フレーム時間とPSSはソフトウェア描画のエミュレーターで採った診断値。ビルドとの並行動作と同一プロセス内での方式切り替えを含むため、方式の速度比較や実機でのフレームレートの判断には使えない。生ログは `.tools/rev4-glass` の `*-gfxinfo.txt`、`*-memory.txt`。集計は `Measure-Grid.ps1`。

本体ではAurioの縁の屈折を維持し、前景のアイコンと曲情報を背景記録から外したまま、文字帯にかかる細い境界のコントラストを局所的に抑えた。描画に失敗した場合はその面を軽量描画に切り替える。既存版と同じBackdropの依存関係で統合した。
