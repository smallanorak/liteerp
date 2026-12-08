<template>
  <div class="page">
    <el-tabs v-model="tab" class="cs-tabs">
      <!-- ==================== 接入配置 ==================== -->
      <el-tab-pane label="接入配置" name="platform">
        <p class="muted" style="margin-top: 0">
          凭据来自 FAQ 平台：先在平台控制台注册账号，在「接入凭据」里申请 appId / appSecret（明文只显示一次），
          填到这里保存即生效。AppSecret 只存密文，页面只回掩码；改完不用重启。
        </p>
        <el-form label-width="120px" style="max-width: 760px">
          <el-form-item label="启用远程">
            <el-switch v-model="faqForm.enabled" />
            <span class="muted" style="margin-left: 12px">关闭后只走本地话术与降级话术</span>
          </el-form-item>
          <el-form-item label="服务地址">
            <el-input v-model="faqForm.baseUrl" placeholder="如 http://127.0.0.1:8080，结尾不要带斜杠" />
          </el-form-item>
          <el-form-item label="appId">
            <el-input v-model="faqForm.appId" placeholder="平台签发的接入标识，如 faq_x6wn0xuob8cwkmcf" />
          </el-form-item>
          <el-form-item label="appSecret">
            <el-input
              v-model="faqForm.appSecret"
              type="password"
              show-password
              :placeholder="faq.hasSecret ? `已保存 ${faq.appSecretMasked}，留空表示不修改` : '平台只显示一次，粘贴后保存'"
            />
          </el-form-item>
          <el-form-item label="助手标题">
            <el-input v-model="faqForm.title" />
          </el-form-item>
          <el-form-item label="欢迎语">
            <el-input v-model="faqForm.greeting" type="textarea" :rows="2" />
          </el-form-item>
          <el-form-item label="降级话术">
            <el-input
              v-model="faqForm.degradeReply"
              type="textarea"
              :rows="2"
              placeholder="平台连不上时给用户看的话，留空用内置兜底"
            />
          </el-form-item>
          <el-form-item label="缓存与限流">
            <el-input-number v-model="faqForm.cacheTtlSeconds" :min="0" :max="86400" :step="60" />
            <span class="muted" style="margin: 0 12px">秒缓存</span>
            <el-input-number v-model="faqForm.rateLimitPerMinute" :min="0" :max="600" />
            <span class="muted" style="margin-left: 12px">次/人/分钟，0 表示不限</span>
          </el-form-item>
          <el-form-item label="本地话术">
            <el-switch v-model="faqForm.localPhraseEnabled" />
            <span class="muted" style="margin-left: 12px">命中即本地作答，不消耗平台额度</span>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" :disabled="!can('cs:setting')" :loading="faqSaving" @click="saveFaqConfig">
              保存配置
            </el-button>
            <el-button :disabled="!can('cs:setting')" :loading="faqTesting" @click="testFaqConfig">
              测试连接
            </el-button>
            <span class="muted" style="margin-left: 12px">{{ faqTestText }}</span>
          </el-form-item>
        </el-form>
        <el-descriptions :column="3" border size="small" style="max-width: 760px">
          <el-descriptions-item label="配置来源">{{ faq.source }}</el-descriptions-item>
          <el-descriptions-item label="上次测试">{{ faq.lastTestMessage || '未测试' }}</el-descriptions-item>
          <el-descriptions-item label="内置+自定义话术">{{ status.phraseCount ?? '-' }} 条</el-descriptions-item>
        </el-descriptions>
      </el-tab-pane>

      <!-- ==================== 常用对话 ==================== -->
      <el-tab-pane label="常用对话" name="phrases">
        <p class="muted" style="margin-top: 0">
          命中即本地作答，不发远程、不消耗平台额度。问题里包含任一关键词就算命中，多个关键词用逗号分隔；
          内置话术已在生效，这里维护的是租户自己的补充。
        </p>
        <el-table :data="phrases" border size="small" empty-text="还没有自定义话术，内置话术已在生效">
          <el-table-column prop="title" label="标题" width="160" />
          <el-table-column prop="keywords" label="关键词（逗号分隔）" min-width="200" />
          <el-table-column prop="answer" label="回复内容" min-width="240" show-overflow-tooltip />
          <el-table-column label="分类" width="100">
            <template #default="{ row }">{{ row.category || '未分类' }}</template>
          </el-table-column>
          <el-table-column label="生效通道" width="120">
            <template #default="{ row }">{{ channelText(row.channelScope) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="130" align="center">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!can('cs:setting')" @click="openPhrase(row)">编辑</el-button>
              <el-button link type="danger" :disabled="!can('cs:setting')" @click="removePhrase(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-button style="margin-top: 12px" :disabled="!can('cs:setting')" @click="openPhrase(null)">
          新增话术
        </el-button>
      </el-tab-pane>

      <!-- ==================== 敏感词 ==================== -->
      <el-tab-pane label="敏感词" name="words">
        <p class="muted" style="margin-top: 0">
          动作含义：<b>BLOCK</b> 命中即拒答；<b>ALLOW</b> 显式豁免（连内置词一起跳过）；
          <b>MASK</b> 把命中片段替换为 <b>***</b> 后继续作答；<b>WARN</b> 只记录不拦人。
          内置词在代码里兜底，这里只维护租户自己的增补与豁免。
        </p>
        <div class="toolbar">
          <el-select v-model="wordFilter.category" clearable placeholder="全部类别" style="width: 150px">
            <el-option label="违规内容" value="SENSITIVE" />
            <el-option label="非业务话题" value="OFF_TOPIC" />
            <el-option label="广告导流" value="AD" />
            <el-option label="他人隐私" value="PRIVACY" />
          </el-select>
          <el-input v-model="wordFilter.keyword" clearable placeholder="按词条搜索" style="width: 220px" />
          <el-button @click="loadWords">查询</el-button>
          <span class="spacer" />
          <el-button :disabled="!can('cs:setting')" @click="checkVisible = true">检测一段文本</el-button>
          <el-button type="primary" :disabled="!can('cs:setting')" @click="openWord(null)">新增词条</el-button>
        </div>
        <el-table :data="words" border size="small" empty-text="还没有自定义词条，内置词库已在生效">
          <el-table-column prop="displayWord" label="词条" min-width="150" />
          <el-table-column label="类别" width="120">
            <template #default="{ row }">
              <el-tag size="small" effect="plain">{{ categoryText(row.category) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="动作" width="110">
            <template #default="{ row }">
              <el-tag size="small" :type="actionType(row.action)">{{ actionText(row.action) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="范围" width="90">
            <template #default="{ row }">{{ row.scope === 'BOTH' ? '输入+输出' : row.scope === 'INPUT' ? '仅输入' : '仅输出' }}</template>
          </el-table-column>
          <el-table-column label="通道" width="140">
            <template #default="{ row }">{{ channelsText(row.channelScope) }}</template>
          </el-table-column>
          <el-table-column prop="reply" label="命中话术" min-width="200" show-overflow-tooltip />
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150" align="center">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!can('cs:setting')" @click="openWord(row)">编辑</el-button>
              <el-button link type="danger" :disabled="!can('cs:setting')" @click="removeWord(row)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <!-- ==================== 通道围栏 ==================== -->
      <el-tab-pane label="通道围栏" name="fences">
        <p class="muted" style="margin-top: 0">
          通道决定"从哪个入口问"，围栏决定"这个入口现在让不让问、让谁问、能问几次"。
          命中任何一条即短路返回统一话术，不发远程、不消耗平台额度。
        </p>
        <el-table :data="fences" border size="small">
          <el-table-column label="通道" width="150">
            <template #default="{ row }">{{ channelText(row.channel) }}</template>
          </el-table-column>
          <el-table-column label="开放" width="80" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.enabled ? 'success' : 'danger'">{{ row.enabled ? '开' : '关' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="登录要求" width="100" align="center">
            <template #default="{ row }">{{ row.requireLogin ? '必须登录' : '不限' }}</template>
          </el-table-column>
          <el-table-column prop="allowedRoles" label="角色白名单" min-width="140">
            <template #default="{ row }">{{ rolesText(row.allowedRoles) }}</template>
          </el-table-column>
          <el-table-column label="服务时段" width="120">
            <template #default="{ row }">{{ row.serviceFrom ? `${row.serviceFrom}–${row.serviceTo}` : '7×24' }}</template>
          </el-table-column>
          <el-table-column label="频次（分钟/日）" width="130">
            <template #default="{ row }">{{ row.userPerMinute || '不限' }} / {{ row.userPerDay || '不限' }}</template>
          </el-table-column>
          <el-table-column label="单会话轮次" width="110" align="center">
            <template #default="{ row }">{{ row.maxRounds || '不限' }}</template>
          </el-table-column>
          <el-table-column label="能力" min-width="140">
            <template #default="{ row }">
              <el-tag v-if="row.allowRemote" size="small" effect="plain">远程</el-tag>
              <el-tag v-if="row.allowStream" size="small" effect="plain">流式</el-tag>
              <el-tag v-if="row.allowFeedback" size="small" effect="plain">评价</el-tag>
              <span v-if="!row.allowRemote && !row.allowStream && !row.allowFeedback" class="muted">仅本地</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" align="center">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!can('cs:setting')" @click="openFence(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
        <p class="muted" style="margin-top: 10px">
          对外 OpenAPI 通道默认关闭；要开放时先在这里把「开放」打开，再到「对外接入」页签签发凭据。
          凭据只代表租户允许这个集成进来，进来之后仍走同一套围栏、敏感词、话术与额度。
        </p>
      </el-tab-pane>

      <!-- ==================== 对外接入 ==================== -->
      <el-tab-pane label="对外接入" name="openapi">
        <p class="muted" style="margin-top: 0">
          第三方系统用请求头 <b>X-CS-Key</b> 调 <b>POST /api/cs/openapi/ask</b>，请求体与站内一致
          （question / topK / sessionId）。密钥只在新建或轮换时显示一次，库里只存哈希，丢了只能轮换。
          该通道的启停、时段、频次在「通道围栏」里配置。
        </p>
        <div class="toolbar">
          <el-button type="primary" :disabled="!can('cs:setting')" @click="openKey(null)">新建凭据</el-button>
          <span class="spacer" />
          <span class="muted">当前额度存储：{{ status.quotaStore === 'jdbc' ? '数据库（多实例共享）' : '内存（单实例）' }}</span>
        </div>
        <el-table :data="keys" border size="small" empty-text="还没有对外接入凭据">
          <el-table-column prop="name" label="名称" min-width="160" />
          <el-table-column prop="keyPrefix" label="密钥前缀" width="140" />
          <el-table-column label="状态" width="90" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '启用' : '停用' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="有效期" width="170">
            <template #default="{ row }">{{ row.expiresAt || '长期有效' }}</template>
          </el-table-column>
          <el-table-column label="最后使用" width="170">
            <template #default="{ row }">{{ row.lastUsedAt || '未使用' }}</template>
          </el-table-column>
          <el-table-column label="操作" width="170" align="center">
            <template #default="{ row }">
              <el-button link type="primary" :disabled="!can('cs:setting')" @click="rotateKey(row)">轮换</el-button>
              <el-button link type="danger" :disabled="!can('cs:setting')" @click="removeKey(row)">吊销</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>
    </el-tabs>

    <!-- 接入配置：话术弹窗 -->
    <el-dialog v-model="phraseVisible" :title="phraseForm.id ? '编辑话术' : '新增话术'" width="560px">
      <el-form label-width="96px">
        <el-form-item label="标题">
          <el-input v-model="phraseForm.title" placeholder="如：新增采购订单" />
        </el-form-item>
        <el-form-item label="关键词">
          <el-input v-model="phraseForm.keywords" placeholder="多个用逗号分隔，问题里包含任一个即命中" />
        </el-form-item>
        <el-form-item label="分类">
          <el-input v-model="phraseForm.category" placeholder="运营标签，如：采购、库存；只用于分组，不参与匹配" />
        </el-form-item>
        <el-form-item label="生效通道">
          <el-select v-model="phraseForm.channelScope" style="width: 100%">
            <el-option label="全通道（推荐）" value="" />
            <el-option label="站内悬浮窗" value="WEB_WIDGET" />
            <el-option label="移动端 H5" value="MOBILE_WEB" />
            <el-option label="对外 OpenAPI" value="OPENAPI" />
          </el-select>
        </el-form-item>
        <el-form-item label="回复内容">
          <el-input v-model="phraseForm.answer" type="textarea" :rows="4" />
        </el-form-item>
        <el-form-item label="排序">
          <el-input-number v-model="phraseForm.sortNo" :min="0" :max="999" />
          <el-switch v-model="phraseForm.enabled" style="margin-left: 16px" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="phraseVisible = false">取消</el-button>
        <el-button type="primary" :loading="phraseSaving" @click="savePhrase">保存</el-button>
      </template>
    </el-dialog>

    <!-- 敏感词弹窗 -->
    <el-dialog v-model="wordVisible" :title="wordForm.id ? '编辑敏感词' : '新增敏感词'" width="600px">
      <el-form label-width="96px">
        <el-form-item label="词条">
          <el-input v-model="wordForm.word" placeholder="如：虚开发票；入库前会自动去掉空格和符号" />
        </el-form-item>
        <el-form-item label="类别">
          <el-select v-model="wordForm.category" style="width: 180px">
            <el-option label="违规内容" value="SENSITIVE" />
            <el-option label="非业务话题" value="OFF_TOPIC" />
            <el-option label="广告导流" value="AD" />
            <el-option label="他人隐私" value="PRIVACY" />
          </el-select>
        </el-form-item>
        <el-form-item label="动作">
          <el-radio-group v-model="wordForm.action">
            <el-radio-button value="BLOCK">拦截</el-radio-button>
            <el-radio-button value="MASK">脱敏</el-radio-button>
            <el-radio-button value="WARN">仅记录</el-radio-button>
            <el-radio-button value="ALLOW">豁免</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="作用范围">
          <el-radio-group v-model="wordForm.scope">
            <el-radio-button value="BOTH">输入+输出</el-radio-button>
            <el-radio-button value="INPUT">仅输入</el-radio-button>
            <el-radio-button value="OUTPUT">仅输出</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="适用通道">
          <el-select v-model="wordForm.channels" multiple collapse-tags placeholder="不选表示全部通道" style="width: 100%">
            <el-option label="站内悬浮窗" value="WEB_WIDGET" />
            <el-option label="移动端 H5" value="MOBILE_WEB" />
            <el-option label="对外 OpenAPI" value="OPENAPI" />
          </el-select>
        </el-form-item>
        <el-form-item label="命中话术">
          <el-input
            v-model="wordForm.reply"
            type="textarea"
            :rows="2"
            :placeholder="wordForm.action === 'MASK' ? '脱敏动作固定替换为 ***，这里不用填' : '留空按类别取默认话术'"
            :disabled="wordForm.action === 'MASK'"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="wordForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="wordVisible = false">取消</el-button>
        <el-button type="primary" :loading="wordSaving" @click="saveWord">保存</el-button>
      </template>
    </el-dialog>

    <!-- 文本检测抽屉 -->
    <el-dialog v-model="checkVisible" title="检测一段文本" width="620px">
      <p class="muted" style="margin-top: 0">只看命中结果，不改任何配置。发版前用它确认新词不会误杀正常问题。</p>
      <el-input v-model="checkForm.text" type="textarea" :rows="3" placeholder="粘贴一句用户可能问的话" />
      <div style="margin-top: 12px">
        <el-select v-model="checkForm.channel" clearable placeholder="不限通道" style="width: 180px">
          <el-option label="站内悬浮窗" value="WEB_WIDGET" />
          <el-option label="移动端 H5" value="MOBILE_WEB" />
          <el-option label="对外 OpenAPI" value="OPENAPI" />
        </el-select>
        <el-button type="primary" :loading="checking" style="margin-left: 12px" @click="runCheck">检测</el-button>
      </div>
      <el-table :data="checkHits" border size="small" style="margin-top: 12px" empty-text="没有命中">
        <el-table-column prop="word" label="命中词" min-width="150" />
        <el-table-column prop="category" label="类别" width="130" />
        <el-table-column prop="action" label="动作" width="100" />
        <el-table-column prop="source" label="来源" width="110" />
      </el-table>
      <template #footer>
        <el-button @click="checkVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 围栏弹窗 -->
    <el-dialog v-model="fenceVisible" :title="`通道围栏 · ${channelText(fenceForm.channel)}`" width="640px">
      <el-form label-width="120px">
        <el-form-item label="开放通道">
          <el-switch v-model="fenceForm.enabled" />
        </el-form-item>
        <el-form-item label="必须登录">
          <el-switch v-model="fenceForm.requireLogin" />
        </el-form-item>
        <el-form-item label="角色白名单">
          <el-input v-model="fenceForm.allowedRoles" placeholder="如 ADMIN,DEPT_MANAGER；留空表示不限" />
        </el-form-item>
        <el-form-item label="服务时段">
          <el-time-picker
            v-model="fenceForm.serviceFrom"
            format="HH:mm"
            value-format="HH:mm"
            placeholder="开始"
            style="width: 140px"
          />
          <span class="muted" style="margin: 0 8px">至</span>
          <el-time-picker
            v-model="fenceForm.serviceTo"
            format="HH:mm"
            value-format="HH:mm"
            placeholder="结束"
            style="width: 140px"
          />
          <span class="muted" style="margin-left: 10px">留空表示 7×24；跨零点直接填 22:00–02:00</span>
        </el-form-item>
        <el-form-item label="每分钟上限">
          <el-input-number v-model="fenceForm.userPerMinute" :min="0" :max="600" />
          <span class="muted" style="margin-left: 10px">0 表示不限</span>
        </el-form-item>
        <el-form-item label="每日上限">
          <el-input-number v-model="fenceForm.userPerDay" :min="0" :max="10000" />
          <span class="muted" style="margin-left: 10px">0 表示不限</span>
        </el-form-item>
        <el-form-item label="单会话轮次">
          <el-input-number v-model="fenceForm.maxRounds" :min="0" :max="1000" />
          <span class="muted" style="margin-left: 10px">0 表示不限</span>
        </el-form-item>
        <el-form-item label="能力">
          <el-checkbox v-model="fenceForm.allowRemote">允许远程</el-checkbox>
          <el-checkbox v-model="fenceForm.allowStream">允许流式</el-checkbox>
          <el-checkbox v-model="fenceForm.allowFeedback">允许评价</el-checkbox>
        </el-form-item>
        <el-form-item label="围栏话术">
          <el-input v-model="fenceForm.fenceReply" type="textarea" :rows="2" placeholder="命中围栏时给用户看的话，留空用默认" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="fenceVisible = false">取消</el-button>
        <el-button type="primary" :loading="fenceSaving" @click="saveFence">保存</el-button>
      </template>
    </el-dialog>

    <!-- 对外接入：新建凭据 -->
    <el-dialog v-model="keyVisible" title="新建对外接入凭据" width="520px">
      <el-form label-width="96px">
        <el-form-item label="名称">
          <el-input v-model="keyForm.name" placeholder="如：客服机器人、官网在线咨询" />
        </el-form-item>
        <el-form-item label="有效期">
          <el-date-picker
            v-model="keyForm.expiresAt"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="留空表示长期有效"
            style="width: 100%"
          />
        </el-form-item>
      </el-form>
      <p class="muted">创建后会显示一次完整密钥，关掉弹窗就再也看不到。</p>
      <template #footer>
        <el-button @click="keyVisible = false">取消</el-button>
        <el-button type="primary" :loading="keySaving" @click="saveKey">创建</el-button>
      </template>
    </el-dialog>

    <!-- 对外接入：一次性明文 -->
    <el-dialog v-model="keyIssuedVisible" title="请立即复制密钥" width="560px">
      <p class="muted" style="margin-top: 0">
        这是完整密钥的唯一一次显示。关闭后只能看到前缀，丢失请回列表轮换。
      </p>
      <el-input :model-value="issuedKey" readonly>
        <template #append>
          <el-button @click="copyIssuedKey">复制</el-button>
        </template>
      </el-input>
      <template #footer>
        <el-button type="primary" @click="keyIssuedVisible = false">我已保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { faqApi, csApi } from '../../api'
import { useUserStore } from '../../stores/user'

const userStore = useUserStore()
const can = (code) => userStore.can(code)

const tab = ref('platform')
const status = ref({})

// ---------- 接入配置 ----------
const faq = reactive({ hasSecret: false, appSecretMasked: '', source: 'NONE', lastTestMessage: '' })
const faqForm = reactive({
  enabled: false,
  baseUrl: '',
  appId: '',
  appSecret: '',
  title: '智能助手',
  greeting: '',
  degradeReply: '',
  timeoutMs: 8000,
  maxAttempts: 2,
  cacheTtlSeconds: 600,
  rateLimitPerMinute: 20,
  localPhraseEnabled: true
})
const faqSaving = ref(false)
const faqTesting = ref(false)
const faqTestText = ref('')

// ---------- 常用对话 ----------
const phrases = ref([])
const phraseVisible = ref(false)
const phraseSaving = ref(false)
const phraseForm = reactive({
  id: null, title: '', keywords: '', answer: '', category: '', channelScope: '', sortNo: 0, enabled: true
})

// ---------- 敏感词 ----------
const words = ref([])
const wordFilter = reactive({ category: '', keyword: '' })
const wordVisible = ref(false)
const wordSaving = ref(false)
const wordForm = reactive({
  id: null, word: '', category: 'SENSITIVE', action: 'BLOCK', scope: 'BOTH',
  channels: [], reply: '', enabled: true
})
const checkVisible = ref(false)
const checking = ref(false)
const checkForm = reactive({ text: '', channel: '' })
const checkHits = ref([])

// ---------- 通道围栏 ----------
const fences = ref([])
const fenceVisible = ref(false)
const fenceSaving = ref(false)
const fenceForm = reactive({
  channel: 'WEB_WIDGET', enabled: true, requireLogin: true, allowedRoles: '', serviceFrom: '', serviceTo: '',
  userPerMinute: 20, userPerDay: 300, maxRounds: 0, allowRemote: true, allowStream: true, allowFeedback: true,
  fenceReply: ''
})

// ---------- 对外接入 ----------
const keys = ref([])
const keyVisible = ref(false)
const keySaving = ref(false)
const keyForm = reactive({ name: '', expiresAt: '' })
const keyIssuedVisible = ref(false)
const issuedKey = ref('')

async function load() {
  await Promise.all([loadFaq(), loadPhrases(), loadWords(), loadFences(), loadStatus(), loadKeys()])
}

async function loadStatus() {
  try {
    status.value = (await faqApi.status()) || {}
  } catch (e) {
    status.value = {}
  }
}

async function loadFaq() {
  try {
    const config = await faqApi.config()
    Object.assign(faq, {
      hasSecret: config.hasSecret,
      appSecretMasked: config.appSecretMasked,
      source: config.source,
      lastTestMessage: config.lastTestMessage || ''
    })
    Object.assign(faqForm, {
      enabled: config.enabled,
      baseUrl: config.baseUrl || '',
      appId: config.appId || '',
      // 密钥不回显，留空表示沿用
      appSecret: '',
      title: config.title,
      greeting: config.greeting,
      degradeReply: config.degradeReply,
      timeoutMs: config.timeoutMs,
      maxAttempts: config.maxAttempts,
      cacheTtlSeconds: config.cacheTtlSeconds,
      rateLimitPerMinute: config.rateLimitPerMinute,
      localPhraseEnabled: config.localPhraseEnabled
    })
    faqTestText.value = config.lastTestMessage || ''
  } catch (e) {
    faqTestText.value = '需要「客服配置」权限才能查看接入配置'
  }
}

async function saveFaqConfig() {
  faqSaving.value = true
  try {
    const payload = { ...faqForm }
    // 留空就不传，后端保持原密钥
    if (!payload.appSecret) delete payload.appSecret
    const saved = await faqApi.saveConfig(payload)
    Object.assign(faq, {
      hasSecret: saved.hasSecret,
      appSecretMasked: saved.appSecretMasked,
      source: saved.source
    })
    faqForm.appSecret = ''
    ElMessage.success('已保存，下一个提问就用新配置')
  } finally {
    faqSaving.value = false
  }
}

async function testFaqConfig() {
  faqTesting.value = true
  try {
    const result = await faqApi.testConfig()
    faqTestText.value = result.ok ? `连接正常，耗时 ${result.costMs} ms` : result.message
    if (result.ok) {
      ElMessage.success('连接正常')
    } else {
      ElMessage.warning(result.message)
    }
  } finally {
    faqTesting.value = false
  }
}

async function loadPhrases() {
  try {
    phrases.value = (await faqApi.phrases()) || []
  } catch (e) {
    phrases.value = []
  }
}

function openPhrase(row) {
  Object.assign(phraseForm, row
    ? {
        id: row.id, title: row.title, keywords: row.keywords, answer: row.answer,
        category: row.category || '', channelScope: row.channelScope || '', sortNo: row.sortNo, enabled: row.enabled
      }
    : { id: null, title: '', keywords: '', answer: '', category: '', channelScope: '', sortNo: 0, enabled: true })
  phraseVisible.value = true
}

async function savePhrase() {
  if (!phraseForm.title.trim() || !phraseForm.keywords.trim() || !phraseForm.answer.trim()) {
    ElMessage.warning('标题、关键词、回复内容都要填')
    return
  }
  phraseSaving.value = true
  try {
    await faqApi.savePhrase({ ...phraseForm })
    phraseVisible.value = false
    await loadPhrases()
    ElMessage.success('话术已保存')
  } finally {
    phraseSaving.value = false
  }
}

async function removePhrase(row) {
  await ElMessageBox.confirm(`删除话术「${row.title}」？`, '提示', { type: 'warning' })
  await faqApi.removePhrase(row.id)
  await loadPhrases()
  ElMessage.success('已删除')
}

async function loadWords() {
  try {
    words.value = (await csApi.words({
      category: wordFilter.category || undefined,
      keyword: wordFilter.keyword || undefined
    })) || []
  } catch (e) {
    words.value = []
  }
}

function openWord(row) {
  Object.assign(wordForm, row
    ? {
        id: row.id,
        word: row.displayWord || row.word,
        category: row.category,
        action: row.action,
        scope: row.scope,
        channels: row.channelScope ? row.channelScope.split(',').filter(Boolean) : [],
        reply: row.reply || '',
        enabled: row.enabled
      }
    : { id: null, word: '', category: 'SENSITIVE', action: 'BLOCK', scope: 'BOTH', channels: [], reply: '', enabled: true })
  wordVisible.value = true
}

async function saveWord() {
  if (!wordForm.word.trim()) {
    ElMessage.warning('词条不能为空')
    return
  }
  wordSaving.value = true
  try {
    await csApi.saveWord({
      id: wordForm.id,
      word: wordForm.word.trim(),
      category: wordForm.category,
      action: wordForm.action,
      scope: wordForm.scope,
      channelScope: wordForm.channels.join(','),
      reply: wordForm.reply,
      enabled: wordForm.enabled
    })
    wordVisible.value = false
    await loadWords()
    ElMessage.success('已保存，下一个提问生效')
  } finally {
    wordSaving.value = false
  }
}

async function removeWord(row) {
  await ElMessageBox.confirm(`删除词条「${row.displayWord}」？`, '提示', { type: 'warning' })
  await csApi.removeWord(row.id)
  await loadWords()
  ElMessage.success('已删除')
}

async function runCheck() {
  if (!checkForm.text.trim()) {
    ElMessage.warning('先填一段文本')
    return
  }
  checking.value = true
  try {
    checkHits.value = (await csApi.checkText({
      text: checkForm.text.trim(),
      channel: checkForm.channel || undefined
    })) || []
  } finally {
    checking.value = false
  }
}

async function loadFences() {
  fences.value = (await csApi.fences()) || []
}

function openFence(row) {
  Object.assign(fenceForm, {
    channel: row.channel,
    enabled: row.enabled,
    requireLogin: row.requireLogin,
    allowedRoles: row.allowedRoles || '',
    serviceFrom: row.serviceFrom || '',
    serviceTo: row.serviceTo || '',
    userPerMinute: row.userPerMinute,
    userPerDay: row.userPerDay,
    maxRounds: row.maxRounds,
    allowRemote: row.allowRemote,
    allowStream: row.allowStream,
    allowFeedback: row.allowFeedback,
    fenceReply: row.fenceReply || ''
  })
  fenceVisible.value = true
}

async function saveFence() {
  if (fenceForm.serviceFrom && !fenceForm.serviceTo || !fenceForm.serviceFrom && fenceForm.serviceTo) {
    ElMessage.warning('服务时段的开始和结束要同时填或同时留空')
    return
  }
  if (fenceForm.userPerDay > 0 && fenceForm.userPerDay < fenceForm.userPerMinute) {
    ElMessage.warning('每日上限不该小于每分钟上限，否则个人额度永远先撞日额度')
    return
  }
  fenceSaving.value = true
  try {
    await csApi.saveFence(fenceForm.channel, {
      enabled: fenceForm.enabled,
      requireLogin: fenceForm.requireLogin,
      allowedRoles: fenceForm.allowedRoles,
      serviceFrom: fenceForm.serviceFrom || '',
      serviceTo: fenceForm.serviceTo || '',
      userPerMinute: fenceForm.userPerMinute,
      userPerDay: fenceForm.userPerDay,
      maxRounds: fenceForm.maxRounds,
      allowRemote: fenceForm.allowRemote,
      allowStream: fenceForm.allowStream,
      allowFeedback: fenceForm.allowFeedback,
      fenceReply: fenceForm.fenceReply
    })
    fenceVisible.value = false
    await loadFences()
    ElMessage.success('围栏已保存，下一个请求生效')
  } finally {
    fenceSaving.value = false
  }
}

async function loadKeys() {
  try {
    keys.value = (await csApi.openapiKeys()) || []
  } catch (e) {
    keys.value = []
  }
}

function openKey() {
  Object.assign(keyForm, { name: '', expiresAt: '' })
  keyVisible.value = true
}

async function saveKey() {
  if (!keyForm.name.trim()) {
    ElMessage.warning('先给这把凭据起个名字')
    return
  }
  keySaving.value = true
  try {
    const issued = await csApi.createOpenapiKey({
      name: keyForm.name.trim(),
      expiresAt: keyForm.expiresAt || ''
    })
    keyVisible.value = false
    showIssued(issued.plainKey)
    await loadKeys()
  } finally {
    keySaving.value = false
  }
}

async function rotateKey(row) {
  await ElMessageBox.confirm(
    `轮换「${row.name}」的密钥？旧密钥会立即失效，调用方需要换新密钥。`,
    '提示',
    { type: 'warning' }
  )
  const issued = await csApi.rotateOpenapiKey(row.id)
  showIssued(issued.plainKey)
  await loadKeys()
}

async function removeKey(row) {
  await ElMessageBox.confirm(`吊销「${row.name}」？调用方会立刻无法再问。`, '提示', { type: 'warning' })
  await csApi.removeOpenapiKey(row.id)
  await loadKeys()
  ElMessage.success('已吊销')
}

function showIssued(plainKey) {
  issuedKey.value = plainKey
  keyIssuedVisible.value = true
}

async function copyIssuedKey() {
  try {
    await navigator.clipboard.writeText(issuedKey.value)
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.warning('浏览器不允许自动复制，请手动选中复制')
  }
}

function channelText(channel) {
  if (!channel) {
    return '全通道'
  }
  return { WEB_WIDGET: '站内悬浮窗', MOBILE_WEB: '移动端 H5', OPENAPI: '对外 OpenAPI' }[channel] || channel
}

/** 逗号分隔的通道转中文；空表示全部通道。 */
function channelsText(scope) {
  if (!scope) {
    return '全部'
  }
  return scope.split(',').filter(Boolean).map(channelText).join('、')
}

/** 角色 code 转中文；未知 code 原样保留，避免把自定义角色显示成空白。 */
function rolesText(roles) {
  if (!roles) {
    return '不限'
  }
  const names = {
    ADMIN: '系统管理员',
    DEPT_MANAGER: '部门经理',
    PURCHASER: '采购员',
    SALES: '销售员',
    WAREHOUSE: '仓管员',
    FINANCE: '财务',
    VIEWER: '演示访客'
  }
  return roles.split(/[,，]/).filter(Boolean).map((code) => names[code.trim()] || code.trim()).join('、')
}

function categoryText(category) {
  return {
    SENSITIVE: '违规内容',
    OFF_TOPIC: '非业务话题',
    AD: '广告导流',
    PRIVACY: '他人隐私'
  }[category] || category
}

function actionType(action) {
  return { BLOCK: 'danger', MASK: 'primary', WARN: 'warning', ALLOW: 'success' }[action] || 'info'
}

function actionText(action) {
  return { BLOCK: '拦截', MASK: '脱敏', WARN: '仅记录', ALLOW: '豁免' }[action] || action
}

onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.spacer {
  flex: 1;
}

.cs-tabs :deep(.el-tabs__header) {
  margin-bottom: 16px;
}
</style>
