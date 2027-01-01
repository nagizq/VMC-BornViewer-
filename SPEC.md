# VMC-BornViewer- 仕様書 (SPEC)

## 1. 概要
本ドキュメントは、VMC Protocol (`/VMC/Ext/Bone/Pos`) を介したボーン姿勢データの送受信における、**基準52ボーン（Unity Humanoid 準拠）** に対する両アプリの実装状況を定義する。

- **NagiVMC-Studio**（送信側）: 凍結維持（変更対象外）
- **VMC-BornViewer-**（受信・デバッグビューア側）: 受信ボーン参照・描画の拡張対象

---

## 2. 基準52ボーンの内訳
| カテゴリ | ボーン数 | 内訳 |
| --- | ---: | --- |
| 体幹 (Trunk / Head) | 6 | `Hips`, `Spine`, `Chest`, `UpperChest`, `Neck`, `Head` |
| 腕 (Arms) | 8 | `LeftShoulder`, `LeftUpperArm`, `LeftLowerArm`, `LeftHand`, `RightShoulder`, `RightUpperArm`, `RightLowerArm`, `RightHand` |
| 指 (Fingers) | 30 | 左右各15ボーン（Thumb / Index / Middle / Ring / Little の Proximal / Intermediate / Distal） |
| 脚 (Legs) | 8 | `LeftUpperLeg`, `LeftLowerLeg`, `LeftFoot`, `LeftToes`, `RightUpperLeg`, `RightLowerLeg`, `RightFoot`, `RightToes` |
| **合計** | **52** | |

---

## 3. 両アプリの実装状況

| アプリ | 実装状況 | 備考 |
| --- | --- | --- |
| **NagiVMC-Studio** | **41 / 52 送信済み**（欠損 11） | 凍結維持 |
| **VMC-BornViewer-（拡張前）** | **6 / 52** | `LeftUpperArm`, `LeftLowerArm`, `RightUpperArm`, `RightLowerArm`, `LeftFoot`, `RightFoot` |
| **VMC-BornViewer-（拡張後）** | **13 / 52** | 既存6ボーン + 新規7ボーンを `bones` マップから参照して描画 |

---

## 4. VMC-BornViewer- 描画対象ボーン一覧（13 / 52）

### 既存ボーン（6）
- `LeftUpperArm`
- `LeftLowerArm`
- `RightUpperArm`
- `RightLowerArm`
- `LeftFoot`
- `RightFoot`

### 今回拡張したボーン（7）
- 体幹・頭部: `Spine`, `Chest`, `Head`
- 手部: `LeftHand`, `RightHand`
- 下腿: `LeftLowerLeg`, `RightLowerLeg`

### スコープ外
- 指ボーン（指28ボーンを含む指系ボーン）
- 送信側欠損11ボーン

---

## 5. 擬似3Dプレビュー仕様（`PoseViewerScreen.kt`）
- **描画方式**: Compose `Canvas` のみ（外部3Dライブラリ不使用）で 13 ボーン（`applyInvert` 経由）を3D骨格として描画
- **オービットカメラ操作**:
  - 1本指ドラッグで `yaw`（水平回転）/ `pitch`（垂直回転）を操作
  - ピンチ操作および下部バーの `-` / `+` ボタンで拡大縮小、`正面リセット` ボタンで初期視点（`yaw=0°`, `pitch=16°`, `zoom=1.0x`）へ復帰
- **透視投影 & Z-sort**: 3D座標をカメラ空間へ回転・透視投影し、ボーン線分と関節マーカーを奥行き（Z値）の遠い順に描画（手前は太く濃く、奥は細く薄くアルファ補正）
- **補助表示**:
  - XZ平面の床グリッド（`y = 0`）
  - 右上のカメラ連動 **XYZ 軸ギズモ**（X=赤, Y=緑, Z=青）
  - 上部左右の **`L` / `R`** バッジ（`mirrorLeftRight` が ON の場合は反転状態が分かるよう強調表示）

---

## 6. 受信ログ・ステータス表示のチラつき対策
- **UI 更新スロットル**: UDP受信（`bones` マップおよび 1秒ウィンドウ `timestamps` の更新）は毎パケット全件処理しつつ、`Rate`（pkt/s）および `Last:` の UI 状態更新を約 **150ms 間隔** で間引き、高頻度受信時の再描画負荷・チラつきを抑制
- **等幅数字（`tnum`）**: `Rate` / ログ / カメラ数値表示に `fontFeatureSettings = "tnum"` と 1行省略（`TextOverflow.Ellipsis`）を適用し、桁数変化によるレイアウト揺れを防止

---

## 7. 軸変換基準・`restQuat`・1段スパイク制限の適用順
1. **上流 `pose_frame` 受信**（`PoseFrameJsonDecoder`）
   - `type == "pose_frame"` かつ `ok == true` のみ採用（`vision_probe` 等は非ポーズログへ分離）。
   - COCO 0〜4（顔キーポイント）由来の推定を除外し、`q` を正規化。
2. **軸変換基準（`CoordinateBasis`）＋ 1段スパイク制限・SLERP 平滑化**（`PoseFrameController`）
   - `CoordinateBasis.CAMERA_2D_UPRIGHT`: `hips.cx / cy` を画面内へクランプ（`X: [-0.6, 0.6]`, `Y: [0.45, 1.25]`）し、`Hips` ±160〜180° 帯の折り返しは最短弧（`angularDistanceRad`）で扱う。
   - **1段スパイク制限**（`spikeLimiterEnabled` 既定 ON, `maxDeltaDeg = 45°`）: 直前採用クォータニオンからの角距離が `45°` を超える単発フレームは SLERP 上限クランプで抑え（`Spk` カウント加算・基準サンプル非汚染）、2フレーム連続で閾値を超えた場合のみ実動作として追従許可する。その後デッドバンド＋SLERP 平滑化＋TTL（`2000ms`）保持を適用。
3. **`restQuat` 相対適用**（`PoseFrameController.applyRestOffset`）
   - 「基準セット（ゼロ点）」で直近2秒の球面平均を保存し、`inverse(restQuat) * smoothedRawRot` を適用（`Hips` は `Invert Hips 180°` 正立維持のため対象外）。
4. **`InvertFlags` 適用**（`PoseFrameController.resolveBoneRotation`）
   - `mirrorLeftRight` → `invertX / invertY / invertZ / negateW`＋正規化 → `invertHips180` の固定順で適用し、3D 描画へ渡す。


