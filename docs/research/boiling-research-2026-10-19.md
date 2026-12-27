# 光追画面 boiling：原始资料核查（2026-10-19）

范围：研究笔记，不修改渲染源码、配置或部署。当前工程已恢复正式 0.5；以下算法效果不等于本工程已复现或已修复。

## ReSTIR 的 boiling 与样本相关性

**确有专门研究和现成实现。** NVIDIA 文档直接称其为 boiling，并配有动画。该词描述可见伪影，不能仅凭外观确定唯一成因。

### 1. 官方已经明确讨论 boiling

RTXDI 的 [Noise and Bias Guide](https://github.com/NVIDIA-RTX/RTXDI/blob/main/Doc/NoiseAndBias.md#stages-of-importance-resampling) 指出：稀疏、高噪声的初始样本进入时空复用后会出现 boiling。提高有效初始采样质量、在适合的大场景中使用 ReGIR，是减少此类问题的方向。

同一文档的 [Denoiser friendliness](https://github.com/NVIDIA-RTX/RTXDI/blob/main/Doc/NoiseAndBias.md#denoiser-friendliness) 说明：只做时间复用会产生持久亮斑，移动时样本还会聚成亮簇；降噪器可能误判这些相关斑块。缩短复用历史会增加噪声；增加空间复用有性能和偏差方面的取舍。

这说明“静止稳定”并不足以证明移动质量好，也说明采样器与降噪器需要共同设计；不能据此断言 Caustica 的 RR 输入已存在某一确定错误。

### 2. 现成的 BoilingFilter 实际做什么

官方 [通用实现及原因注释](https://github.com/NVIDIA-RTX/RTXDI-Library/blob/main/Include/Rtxdi/Utils/BoilingFilter.hlsli) 给出的机制是：难以抽到、但对附近大片表面都重要的光样本被发现后，经复用传播，形成闪亮斑块。过滤器计算线程组内非零权重均值，标记权重显著超标的 reservoir。

- [DI 包装](https://github.com/NVIDIA-RTX/RTXDI-Library/blob/main/Include/Rtxdi/DI/BoilingFilter.hlsli)：输入是 reservoir 的 `weightSum`，命中后直接换成空 reservoir；建议放在时间复用末尾。
- [GI 包装](https://github.com/NVIDIA-RTX/RTXDI-Library/blob/main/Include/Rtxdi/GI/BoilingFilter.hlsli)：使用 `luminance(radiance) × weightSum`，命中后同样清空。

成本与局限：实现包含 wave 归约、共享内存及两次线程组同步；不是零开销。DI 注释允许计算着色器原地调用，若时间复用使用 raygen，则需独立 pass。**从删样本代码推断**，它不能被宣称为保持真实亮度的无偏修复；稀有但正确的高能量贡献也可能被删掉，需验证亮度、细节和阴影。它处理 reservoir 离群传播，不是适用于所有 RR boiling 的通用滤镜。

### 3. 学术研究：从源头降低相关性

[Sawhney 等：Decorrelating ReSTIR Samplers via MCMC Mutations，TOG 2024](https://research.nvidia.com/labs/rtr/publication/sawhney2022decorrelating/) 研究时空复用的相关伪影及重复样本造成的样本贫化。作者在 reservoir 复用中插入 MCMC 扰动，在难采样光照、光滑材质场景改善质量，并声明不引入偏差；摘要报告每样本每帧一次扰动即可取得改善。这是采样算法改动，摘要不足以给出 Caustica 的性能收益或成本。

[Junkins 等：Compatibility-Guided Neighbor Selection for ReSTIR，HPG 2026](https://research.nvidia.com/labs/rtr/publication/junkins2026compatibility/) 研究空间邻居选择中的误差—相关性权衡。论文摘要报告其测试中的时间协方差降低 22–49%，增量成本 2–5%；这些数字仅适用于论文实验，不能移作本工程承诺。

## 不依赖ReSTIR的时域降噪研究

### 4. SVGF：低采样输入的时空重建（HPG 2017）

[Schied 等：Spatiotemporal Variance-Guided Filtering](https://research.nvidia.com/labs/rtr/publication/schied2017spatiotemporal/) 以每像素一条路径为目标，结合历史积累、亮度方差估计与分层空间滤波，在不同尺度区分噪声和细节。这是研究低采样画面如何保持时间稳定的基础工作，不是RR接口参数说明。

### 5. A-SVGF：区分真实变化与随机噪声（HPG 2018）

[Schied、Peters、Dachsbacher：Gradient Estimation for Real-time Adaptive Temporal Filtering](https://momentsingraphics.de/HPG2018.html) 对前帧样本前向投影，并使用相同随机序列重新计算着色，估计时间梯度，再逐像素调整历史积累。它研究如何及时丢弃过时历史，同时降低拖影和延迟、改善时间稳定性；作者页面同时提供论文、视频和Shader代码。

### 6. NRD：已有降噪库的工程要求

[NVIDIA NRD 的输入要求](https://github.com/NVIDIA-RTX/NRD#noisy-inputs) 强调输入应在有限历史内收敛，高能量离群样本很难处理。[采样序列说明](https://github.com/NVIDIA-RTX/NRD#interaction-with-low-discrepancy-samplers-blue-noise) 直接讨论残余boiling，以及严重欠采样的斑块在运动中闪烁；[历史置信度](https://github.com/NVIDIA-RTX/NRD#history-confidence) 用于控制过时历史。NRD是独立降噪库，文档不能被当成DLSS RR内部实现或可直接套用的RR设置。

## 与当前 Caustica 现象的边界

- 用户已观察到：ReSTIR 关闭也有受光墙地面 boiling；可见自发光占画面越大越强，隐藏可见自发光后明显减弱。这是项目实测线索，来源为当前排查对话。
- 因而，**不能把全部现象归因于 ReSTIR reservoir correlation**；正式 0.5 的公共采样与重建链路仍需独立诊断。
- 上述资料证实该类问题有研究、有工程缓解方法，也证实单纯增加复用或延长历史可能产生新问题。没有一项资料证明仅接入 BoilingFilter 就能解决本项目现象。
- 若以后继续开发，应先区分输入中的相关亮簇与重建后出现的斑块，并以移动画面、亮度细节和实际帧时验收；本笔记不启动代码实验。
- 阅读优先级建议（工程推断）：正式0.5在无ReSTIR时也有波动，先参考SVGF/A-SVGF和NRD输入质量要求，建立时域重建的对照；ReSTIR专用BoilingFilter和去相关论文留作未来复用算法的参考，不直接套用到当前RR。
