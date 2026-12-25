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
