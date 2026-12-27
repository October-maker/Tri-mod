---
sender: 示例发件人
subject: 回信功能演示
---

# 排版语法示例

这是一封用于演示 Markdown 排版与脚本块的示例信件，不参与实际加载。

## 列表

- 无序列表项
- 另一个无序列表项
  - 二级缩进项

1. 有序列表项
2. 第二个有序列表项

## 引用与分割线

> 脚本块里的每一行只能写 `name(args...)`，name 必须先在 MailMain 注册。

---

## 图片

![示例图](@TriUI/Tmail/TmailLogo){w=160}

## 附件

```attach title="示例附件：重建投影仪" image="attachments/demo.png"
// 正式信件应在这里写 collect()，并在 MailMain 注册 collect 的具体逻辑
toast("示例：附件已收取")
```

## 回信

```reply speed=24
收到！这是一封由 PL 发出的中文回信示例。
回信正文写在 `---` 之前，之后的脚本在按下“发信”时执行。
---
toast("示例：回信已发送")
```

```tri when=open
// 打开详情后执行一次；toast 是 MailMain 注册的全局动作
toast("示例：when=open 已执行", 2)
```

```tri when=send
toast("示例：回信已发送")
```
