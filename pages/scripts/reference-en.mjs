const replacements = [
  [
    "正式版",
    "Release"
  ],
  [
    " 与 master",
    " and master"
  ],
  [
    "本页提取的声明与读取项一致。",
    "The extracted declarations and configuration keys match."
  ],
  [
    "下文按 master 展示。变更前后分别列出，仅比较本页收录项，不判断方法体行为或二进制兼容性。",
    "The following describes master. Differences are shown separately and cover only listed declarations, not method behavior or binary compatibility."
  ],
  [
    "仅 master",
    "master only"
  ],
  [
    "仅Release",
    "release only"
  ],
  [
    "应用与 HTTP",
    "Application and HTTP"
  ],
  [
    "方法拦截",
    "Method interception"
  ],
  [
    "注解与源码",
    "Annotation and source"
  ],
  [
    "标注位置",
    "Target"
  ],
  [
    "成员声明与默认值",
    "Members and defaults"
  ],
  [
    "| 无 |",
    "| None |"
  ],
  [
    "服务端字段",
    "Server fields"
  ],
  [
    " 的初值。可映射类型取自 CloudOptionsSerializer 的 availableTypes，数组按元素类型判断。",
    " initial values. Mappable types come from CloudOptionsSerializer.availableTypes; arrays are checked by element type."
  ],
  [
    "YAML 路径",
    "YAML path"
  ],
  [
    "| 类型 | Java 初值 |",
    "| Type | Java initial value |"
  ],
  [
    "处理器显式读取的键",
    "Keys explicitly read by processors"
  ],
  [
    "读取位置",
    "Reader"
  ],
  [
    "动态读取点",
    "Dynamic reads"
  ],
  [
    "下列是源码表达式，不能直接当作 YAML 键。Server fields已在上表展开。paramName 来自业务字段或 @Value 路径，name 是读取函数的形参，固定调用参数已在上表列出。",
    "These are source expressions, not literal YAML keys. Server fields are expanded above. paramName comes from a business field or @Value path; name is a reader parameter. Fixed arguments appear above."
  ],
  [
    "、",
    ", "
  ]
]
export function englishReference(body) {
  return replacements.reduce((value, [from, to]) => value.replaceAll(from, to), body)
}
