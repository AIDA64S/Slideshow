# Slideshow 代码审查记录（Minecraft 26.4 / Fabric）

> 基于当前工作区代码与 Minecraft 26.4 字节码静态核对，未实际启动游戏。
> 掉落表缺失为有意为之，不在问题列表中。

## 一、已修复项核对

| # | 问题 | 修改位置 | 核对结论 |
|---|------|----------|----------|
| 2 | 右键方块时客户端返回 `FAIL`，导致手持方块右键时客户端预测放置并回滚闪烁 | `ProjectorBlock.useWithoutItem`（`ProjectorBlock.java:109-120`） | **正确**。客户端现在返回 `SUCCESS`，不再进入 `ItemStack.useOn` 预测逻辑；服务端找不到 BE 时仍返回 `FAIL`。小提示：服务端 `!level.isLoaded(blockPos)` 时也会落到 `SUCCESS`，一般情况下交互发生时方块必然已加载，可接受。 |
| 3 | 纵横比同步使用 BE 中的旧 URL（`data.getLocation()`），而非输入框里的 `mImgUrl` | `ProjectorScreen.containerTick`（`ProjectorScreen.java:323`） | **正确**。改为 `SlideState.getSlide(mImgUrl)`；空串返回 `null`，非法 URI 返回 `IconSlide.DEFAULT_FAILED`（aspect 为 `NaN`），都会走 `Float.isNaN` 分支，不会误同步。 |
| 4 | 网络通道占用 `minecraft:` 命名空间 | `UpdatePayload.java:17` | **基本正确，但路径建议调整**。`Identifier.fromNamespaceAndPath(Slideshow.ID, "-update")` 生成的是 `slide_show:-update`。`isValidPath` 只校验字符（连字符 `-` 合法），因此不会抛异常，但前导连字符不直观，建议写成 `Identifier.fromNamespaceAndPath(Slideshow.ID, "update")`。另外通道名与旧版不同（旧版为 `minecraft:slide_show-update`），由于双端同版本 mod，无兼容问题。 |
| 5 | `ProjectorScreen.removed()` 无条件发包，断线时可能抛 `IllegalStateException` | `ProjectorScreen.java:459-461` | **正确**。增加 `minecraft.getConnection() != null` 守卫。仍存在的改进点见下文“未改动项”。 |
| 6 | `setProjectorBlockEntityData(data, rotation)` 重复触发 `sendBlockUpdated` | `ProjectorBlockEntity.java:44-51` | **正确**。`setBlockAndUpdate` 使用 `UPDATE_ALL`，已包含客户端更新与 BE 数据广播，删除冗余调用后行为一致。仍存在的改进点见下文。 |

以上修改已通过 `./gradlew compileJava compileClientJava --offline` 编译验证。

## 二、未修复的明确问题

1. **`SlideState` 取消逻辑靠状态复用**（`SlideState.java:123-132`）
   - `cancelLoading()` 在 `LOADING` 状态下把 `mState` 设为 `LOADED`，但 `mSlide` 仍是 `IconSlide.DEFAULT_LOADING`，靠这个“不一致”让晚到的 `thenAccept` 走 close 分支。
   - `update()` 中还有 `assert mSlide instanceof ImageSlide`（`SlideState.java:145-153`）。目前正常路径下被移除的 state 不会再进入 `update()`，但这是隐式约定，后续改动极易触发 `AssertionError`。
   - 建议增加显式的 `CLOSED`/`CANCELLED` 状态，而不是复用 `LOADED`。

2. **`ProjectorScreen` 持有 BE 数据的活引用**（`ProjectorScreen.java:118`）
   - `this.data = projectorBlockEntity.getProjectorBlockEntityData()` 直接引用 BE 内可变对象。界面打开期间若收到服务端 BE 同步包，`loadAdditional` 会修改该对象字段，界面状态被悄悄改变。
   - 建议打开界面时保存 `data.copy()` 快照。

3. **`removed()` 无论是否修改都发包和触发方块更新**（`ProjectorScreen.java:424-463`）
   - 打开界面直接关闭也会发送 `UpdatePayload`，服务端执行 `setBlockAndUpdate`。
   - 建议对比快照与当前数据，仅在 URL/颜色/尺寸/偏移/双面/保持比例/旋转发生变化时发送并更新本地方块状态。

4. **`setProjectorBlockEntityData(data, rotation)` 在旋转未变化时也无条件 `setBlockAndUpdate`**（`ProjectorBlockEntity.java:44-51`）
   - `StateHolder.setValue` 在值未变化时返回同一个 `BlockState` 实例，`LevelChunk.setBlockState` 会提前返回，但调用前已经执行 `setChanged()` 和一次方法调用链。
   - 建议先比较 `rotation != currentRotation`，仅在变化时更新方块状态；数据更新只需 `setChanged()` + BE 同步（或保留现有 `setBlockAndUpdate`，但去掉无意义的重复调用）。

5. **`ProjectorScreen.keyPressed` 的 Escape 分支可能 NPE**（`ProjectorScreen.java:349-352`）
   - `Objects.requireNonNull(minecraft.player).closeContainer()` 在断线瞬间按键会抛 NPE，建议判空。

## 三、值得改进的设计点

1. **数据模型封装**
   - `ProjectorBlockEntityData` 是 9 个字段的可变 POJO，setter 全部公开，校验逻辑分散在 `loadAdditional`、`UpdatePayload.isValidData`、界面代码中。
   - 建议改为不可变 `record`，校验放在构造/工厂方法中，BE 只暴露整体替换接口，并区分“仅客户端更新”与“服务端数据+旋转更新”两个方法命名。

2. **`ImageCache` 线程池复用**（`ImageCache.java:48,125-130`）
   - 阻塞的 HTTP 请求、backend 初始化、`CacheStorage` 落盘共用 2~4 线程的固定池。慢响应可能饿死缓存保存与初始化。
   - 建议将网络 IO 与磁盘缓存维护拆分为独立线程池，或给缓存保存专用线程。

3. **`SlideDecodeService` 状态机复杂度**
   - “内存预留 → 重新排队 → 独占预留 → 取消清理 → 完成后若已取消则 close”链路复杂，`MemoryReservation.tryGrow` 的 `used != bytes` 特判、`PreparedGif.transferred` 标记等都是隐式不变量。
   - 方向正确（后台解码 + 主线程上传 + 内存预算 + 取消），建议补充覆盖“取消时恰好完成”“上传队列满”“配置热更新切换线程数”“重复 close”的单元测试/压力测试。

4. **`ProjectorRenderState.updateTransform` 放在 `submit()` 中**（`ProjectorRenderer.java:75`）
   - 26.4 两阶段渲染思路是把派生数据在 extract 阶段算好，submit 只消费快照。矩阵与 `worldBounds` 计算移到 `extractRenderState` 更符合该模型，也避免每帧每投影仪在 submit 中重复计算。

5. **`ProjectorBlock.mirror` 的垂直朝向处理**（`ProjectorBlock.java:90-97`）
   - `FACING` 为 `UP/DOWN` 时，无论 `LEFT_RIGHT` 还是 `FRONT_BACK` 都直接 `CLOCKWISE_180`。对带面内旋转 `ROTATION` 的投影仪，结构方块镜像时可能应翻转而非旋转，建议在结构方块中实测验证。

6. **`Config` 更新非原子**（`Config.java:218-226`）
   - `commitAsync` 在 IO 线程逐个写 `volatile` 字段并重建 `PROXY`，读取方可能短暂看到“新开关 + 旧地址”的组合。建议封装为不可变快照对象整体替换。

7. **`UpdatePayload` 通道名路径建议简化**
   - 将 `"-update"` 改为 `"update"`，与 `Slideshow.id("projector")` 的命名风格保持一致。
