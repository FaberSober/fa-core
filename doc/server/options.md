# 通用下拉选项接口 options

当表单只需要显示名称、提交主键时，调用 `POST /资源路径/options`。后端只查询主键和显示字段，返回可直接传给 Ant Design `Select` 的选项数组。

以会议室为例，用户看到“第一会议室”，表单字段 `roomId` 保存数字 `7`。如果页面已经加载了包含位置、容量和启停状态的会议室列表，直接复用该列表，避免重复请求。当前 OA 预定页仍采用这种方式。

## 1. 声明显示字段

在实体中标记一个非主键的持久化 `String` 字段。下面节选自 `OaMeetingRoom`。

```java
@TableId(type = IdType.AUTO)
private Long id;

@FaOptionLabel
@SqlSearch
private String name;
```

- `@FaOptionLabel` 指定 `label` 的来源。`value` 来自 MyBatis-Plus 主键元数据，字段名无需固定为 `id`。
- `@SqlSearch` 声明参与 `search` 的字段。它与显示字段独立，实体上多个搜索字段按“或”匹配。
- `BaseReadController` 提供端点，`BaseController` 和 `BaseTreeController` 继承该端点。无需重写 Controller。缺少主键、未标记显示字段、标记多个字段或字段类型不符时，查询会抛出业务异常。

## 2. 查询启用的会议室

请求 `POST /api/oa/meetingRoom/options`，请求体使用 `QueryParams`。无筛选条件时传 `{}`。

```json
{
  "query": { "status": 1 },
  "search": "第一",
  "sorter": "name asc,id asc"
}
```

响应类型为 `Ret<List<SelectOption>>`，以下为 `data` 示例。

```json
[
  { "value": 7, "label": "第一会议室" }
]
```

| 参数 | 行为 |
| --- | --- |
| `query` | 沿用通用查询条件。会议室的 `status: 1` 表示启用，接口不会自动追加此条件 |
| `search` | 在 `@SqlSearch` 字段中模糊搜索 |
| `sorter` | 沿用通用排序格式，未指定排序时默认按主键升序 |
| `current`、`pageSize` | 不控制该接口的返回范围。仅取第一页，最多返回 `CommonConstants.QUERY_MAX_COUNT` 条，当前为 1000，不返回总数 |

查询复用 `BaseBiz.parseQuery`，不调用 `list()`、`decorateOne` 或 `decorateList`。启用前确认可见范围和显示内容，尤其要检查仅在自定义列表方法中实现的业务过滤。前端传入的筛选条件不能替代后端权限校验。

## 3. 前端选择和回填

`BaseApi<T, KeyType>` 提供 `options(params?)`。以下示例适用于需要单独加载选项的表单。已从服务端读取的 `roomId` 必须与选项 `value` 类型一致。

```tsx
import { Form, Select } from 'antd';
import type { Fa } from '@fa/ui';
import { meetingRoomApi } from '@features/fa-oa-pages/services';

async function loadRoomOptions(): Promise<Fa.Option<number>[]> {
  const res = await meetingRoomApi.options({ query: { status: 1 }, sorter: 'name asc,id asc' });
  if (res.status !== 200) throw new Error(res.message || '加载会议室失败');
  return res.data;
}

function RoomField({ options }: { options: Fa.Option<number>[] }) {
  return (
    <Form.Item name="roomId" label="会议室">
      <Select options={options} placeholder="请选择会议室" />
    </Form.Item>
  );
}
```

在表单加载时调用 `loadRoomOptions()`，将结果传给 `RoomField`。编辑时通过 `form.setFieldsValue({ roomId: 7 })` 回填。若历史记录关联的会议室已停用，启用列表中没有该选项，应单独保留历史名称。候选项超过上限时，优先使用分页搜索并按 ID 回显。

## 4. 验证

1. 传入启用状态和部分名称，确认只返回匹配的未删除记录，每项仅含 `value` 和 `label`。
2. 用返回的主键回填表单，确认显示名称，提交时得到原主键类型。
3. 检查 [基础查询测试](../../src/test/java/com/faber/core/web/rest/BaseReadControllerTest.java) 中的主键映射与数量上限用例。会议室的接口和回显测试分别位于 `fa-oa` 的 `OaMeetingReserveTest` 和 `fa-oa-pages/services/oa/meetingRoom.test.tsx`。

实现入口包括 [FaOptionLabel](../../src/main/java/com/faber/core/annotation/FaOptionLabel.java)、[BaseReadController](../../src/main/java/com/faber/core/web/rest/BaseReadController.java)、[BaseBiz](../../src/main/java/com/faber/core/web/biz/BaseBiz.java) 和 [SelectOption](../../src/main/java/com/faber/core/vo/utils/SelectOption.java)。
