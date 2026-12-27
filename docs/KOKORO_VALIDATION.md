# Kokoro 离线音色验证原型

隔离验证入口，不进入正式用户路径，未经真机验收不合并。

## 路线
sherpa-onnx 2.0.4（2.x 已移除 espeak-ng，dataDir 留空合法；1.13.3 校验强制要求 espeak-ng-data，留空会静默无声） 静态链接 AAR，构建时从官方 GitHub Release 下载并校验 SHA256，不提交二进制。Kokoro v1.1-zh int8 模型不打进 APK，应用内按需下载，hf-mirror 镜像优先，Hugging Face 官方源兜底，只下载模型不上传正文。

## 许可证
sherpa-onnx Apache 2.0，ONNX Runtime MIT，Kokoro 权重 Apache 2.0。模型包中的 espeak-ng-data 为 GPL 数据，本原型明确排除，不下载不分发，dataDir 留空，中文与英文发音走 lexicon-zh 与 lexicon-us-en，中文分词走 dict。英文混排质量需真机验证。

## 验收
四音色逐个试听。选定固定 sid 后飞行模式锁屏连续朗读十分钟虚构对话，零换声。记录模型加载、首句生成、实时率、电量变化、发热、暂停继续和家人听懂程度。实时率大于 1 或整句异常即停下汇报。
