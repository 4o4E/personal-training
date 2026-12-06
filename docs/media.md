# 动作素材

目录与文字教学随应用提供。动作列表的封面、训练与分化表单中的小演示和预置图解均可离线查看。点击小图或「查看教学」打开同一动作的教学：有视频就播放原片，只有图解就显示原图，没有媒体仍可阅读文字。小图和大图均按原比例完整显示。

动作统一按类型、部位、器械与关键词查找。标记缺失的器械只影响排列顺序；器械条件未知的动作保留原标注。

小演示为 352 × 198、25 帧/秒的静音循环 H.264。训练卡片最宽 112 dp，在 420 dpi 手机占 294 像素宽。列表和训练卡片播放内置演示；打开教学时先看内置预览，原片就绪后切换。只有打开教学才请求原片，写入后复用缓存。

## 来源与维护

- [Hevy](https://hevy.com/)：公开动作目录、中文步骤与缩略图。
- [SmartWorkout](https://smartworkout.app/zh/健身练习库)：线上动作教学和视频。
- [RepDB](https://exercise-dataset.com/)：拉伸插画和动作资料。
- [Workout Guide](https://github.com/bryllim/workout-guide)：小腿拉伸 SVG 分帧。
- 主要与辅助部位以文字显示。

动作身份独立于媒体文件。公开来源图片和视频的缓存位于手机，素材文件不保存在自有后端发行包，也不属于后端完整备份；清除手机缓存或更换设备后，可在有网络时从来源网站重新下载。已有动作图片及 SmartWorkout 动态 MP4 仍可查看或播放；没有可用图片或视频的动作显示文字资料。用户上传的器械图片是另一类资料，仍上传至自有后端并纳入后端资料备份。

自动下载的原片缓存与 APK 内置的小演示独立。新装或清理原片缓存后，小图仍可用；首次打开未缓存的原片需要联网。

SmartWorkout 文字目录由 `tools/collect-smartworkout.py` 和 `tools/build-smartworkout-catalog.py` 维护。使用 `python tools/build-exercise-previews.py <含 sourceId.mp4 的原片目录>` 从完整原片生成去重的小演示与封面；`python tools/build-exercise-posters.py` 从公开预置图解生成小图。生成物随 Android 工程提供，普通构建不需要联网下载或转码。原片不进入 APK 或自有后端发行包。
