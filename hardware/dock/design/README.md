# 底座结构设计 / Dock Structure Design

DeskPara embodied dock 的结构设计文件：手机夹持、可转向底座、SG90 舵机猫耳与声源定位模块外壳。

## 目录

- `stl/` — 可直接切片打印的 STL 文件（底座、底座上盖、底座固定器、舵机固定架、连接器）
- `solidworks/` — SolidWorks 源文件（零件 `*.SLDPRT` 与装配体 `DeskPara 总装.SLDASM`、`手机夹持组装.SLDASM`）
- `renders/` — Keyshot 渲染图（`*.png`）与场景文件（`猫娘桌宠.bip`）

## 说明

- 舵机型号为 Tower Pro Micro Servo SG90，含舵盘（HORN）模型。
- `grider手机.SLDPRT` 为开发用手机占位模型，夹持件（上/下）按此尺寸设计。
- 打印件仅含 `stl/` 中五个零件；耳朵与耳朵底座等外观件请从 SolidWorks 装配体导出或参考渲染图。
