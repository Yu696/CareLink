import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function loginAdmin(page: Page) {
  await page.goto('/login')
  await page.locator('#username').fill('demo_admin')
  await page.locator('#password').fill(process.env.CARELINK_DEMO_PASSWORD!)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.getByRole('heading', { name: '周排班', level: 1 })).toBeVisible()
  await expect(page.locator('.cl-shell')).toBeVisible()
}

/** 医院时区（Asia/Shanghai）的日期字符串；offsetDays=1 表示明天 */
function shanghaiDate(offsetDays = 0): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai' }).format(new Date(Date.now() + offsetDays * 86400000))
}

function dateInfo(dateStr: string) {
  const [year, month, day] = dateStr.split('-').map(Number)
  const date = new Date(Date.UTC(year, month - 1, day))
  const weekdayIndex = date.getUTCDay() || 7
  const thursday = new Date(date)
  thursday.setUTCDate(date.getUTCDate() + 4 - weekdayIndex)
  const weekYear = thursday.getUTCFullYear()
  const yearStart = new Date(Date.UTC(weekYear, 0, 1))
  const week = Math.ceil(((thursday.getTime() - yearStart.getTime()) / 86400000 + 1) / 7)
  return {
    weekCode: `${weekYear}-W${String(week).padStart(2, '0')}`,
    weekday: ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][date.getUTCDay()],
    month,
    day,
  }
}

test('管理员维护排班基础设置：号别、诊室与班次页签', async ({ page }) => {
  await loginAdmin(page)
  await page.getByRole('link', { name: '排班基础设置', exact: true }).click()
  await expect(page.getByRole('heading', { name: '排班基础设置', level: 1 })).toBeVisible()

  // 号别与价格：校验 + 新增 + 重复编码提示
  await expect(page.locator('.sch-table tbody tr').filter({ hasText: 'NORMAL' })).toContainText('普通号')
  await page.getByRole('button', { name: '新增号别' }).first().click()
  const levelDrawer = page.locator('.sch-drawer-panel')
  await levelDrawer.locator('#sch-level-code').fill('E2E_LV_' + randomUUID().slice(0, 4))
  await levelDrawer.locator('#sch-level-name').fill('自动化号别')
  await levelDrawer.locator('#sch-level-fee').fill('0')
  await levelDrawer.getByRole('button', { name: '保存号别' }).click()
  await expect(levelDrawer.getByText('标准挂号费必须大于 0')).toBeVisible()

  const levelCode = 'E2E_LV_' + randomUUID().slice(0, 4)
  await levelDrawer.locator('#sch-level-code').fill(levelCode)
  await levelDrawer.locator('#sch-level-fee').fill('15.5')
  await levelDrawer.locator('#sch-level-sort').fill('1')
  await levelDrawer.getByRole('button', { name: '保存号别' }).click()
  await expect(levelDrawer).toHaveCount(0)
  const levelRow = page.locator('.sch-table tbody tr').filter({ hasText: levelCode })
  await expect(levelRow).toContainText('自动化号别')
  await expect(levelRow).toContainText('¥15.50')

  // 重复编码：抽屉内提示业务冲突
  await page.getByRole('button', { name: '新增号别' }).first().click()
  await levelDrawer.locator('#sch-level-code').fill(levelCode)
  await levelDrawer.locator('#sch-level-name').fill('重复号别')
  await levelDrawer.locator('#sch-level-fee').fill('12')
  await levelDrawer.getByRole('button', { name: '保存号别' }).click()
  await expect(levelDrawer.getByText('号别编码已存在，请更换后重试')).toBeVisible()
  await levelDrawer.getByRole('button', { name: '取消' }).click()

  // 诊室与班次模板页签
  await page.getByRole('tab', { name: '诊室' }).click()
  await expect(page).toHaveURL(/tab=rooms/)
  await expect(page.locator('.sch-table tbody tr').filter({ hasText: '内科一诊室' })).toContainText('内科')
  await page.getByRole('tab', { name: '班次模板' }).click()
  await expect(page).toHaveURL(/tab=shifts/)
  await expect(page.locator('.sch-table tbody tr').filter({ hasText: '上午' })).toContainText('08:00')
})

test('周排班：新建计划、手排、发布、时段停约与停诊、整周下架', async ({ page }) => {
  await loginAdmin(page)
  await page.goto('/admin/scheduling?dept=201&week=2027-W10')
  await expect(page.getByRole('heading', { name: '周排班', level: 1 })).toBeVisible()
  await expect(page.locator('.sch-weeklabel')).toContainText('2027-W10')

  // 新建草稿周计划
  await page.getByRole('button', { name: '新建周计划' }).first().click()
  await page.locator('.sch-modal-panel').getByRole('button', { name: '新建草稿' }).click()
  await expect(page.locator('.sch-calendar')).toBeVisible()
  await expect(page.locator('.sch-weekbar').getByText('草稿', { exact: true })).toBeVisible()

  // 手排：周一 3/8 上午
  await page.getByRole('button', { name: '添加 3月8日 周一 上午 班次' }).click()
  const drawer = page.locator('.sch-drawer-panel')
  await expect(drawer.getByRole('heading', { name: '添加班次' })).toBeVisible()
  await drawer.locator('#sch-sf-duration').fill('50')
  await drawer.getByRole('button', { name: '添加班次', exact: true }).click()
  await expect(drawer.getByText('班次总时长 240 分钟，须能被时段时长整除')).toBeVisible()
  await drawer.locator('#sch-sf-duration').fill('15')
  await drawer.locator('#sch-sf-capacity').fill('2')
  await drawer.getByRole('button', { name: '添加班次', exact: true }).click()
  await expect(drawer).toHaveCount(0)

  const card = page.locator('.sch-card-btn')
  await expect(card).toHaveCount(1)
  await expect(card).toContainText('演示用户 3')
  await expect(card).toContainText('内科一诊室')
  await expect(card).toContainText('普通号 · 32 号')

  // 编辑草稿：容量 2 -> 1
  await card.click()
  await expect(drawer.getByRole('heading', { name: '编辑班次' })).toBeVisible()
  await drawer.locator('#sch-sf-capacity').fill('1')
  await drawer.getByRole('button', { name: '保存修改' }).click()
  await expect(drawer).toHaveCount(0)
  await expect(card).toContainText('普通号 · 16 号')

  // 发布
  await page.getByRole('button', { name: '发布本周' }).click()
  await expect(page.locator('.sch-modal-panel')).toContainText('班次数')
  await page.getByRole('button', { name: '确认发布' }).click()
  await expect(page.locator('.sch-weekbar').getByText('已发布', { exact: true })).toBeVisible()
  await expect(card).toContainText('余 16/16')
  await expect(page.getByRole('button', { name: /添加 3月8日/ })).toHaveCount(0)

  // 查看时段并停约/恢复
  await card.click()
  await expect(drawer.getByRole('heading', { name: '班次详情' })).toBeVisible()
  const slots = drawer.locator('.sch-slot-row')
  await expect(slots).toHaveCount(16)
  await slots.first().getByRole('button', { name: '停约' }).click()
  await page.locator('.sch-modal-panel').getByRole('button', { name: '确认停约' }).click()
  await expect(slots.first()).toContainText('已停约')
  await slots.first().getByRole('button', { name: '恢复' }).click()
  await page.locator('.sch-modal-panel').getByRole('button', { name: '确认恢复' }).click()
  await expect(slots.first()).toContainText('开放预约')

  // 单班停诊
  await drawer.getByRole('button', { name: '停诊该班次' }).click()
  const suspendModal = page.locator('.sch-modal-panel')
  await suspendModal.getByRole('button', { name: '确认停诊' }).click()
  await expect(suspendModal.getByText('请填写停诊原因')).toBeVisible()
  await suspendModal.locator('#sch-suspend-reason').fill('自动化测试停诊')
  await suspendModal.getByRole('button', { name: '确认停诊' }).click()
  await expect(drawer).toHaveCount(0)
  await expect(card).toContainText('已停诊')
  await card.click()
  await expect(drawer.getByRole('heading', { name: '班次详情' })).toBeVisible()
  await expect(drawer.getByRole('button', { name: '停诊该班次' })).toHaveCount(0)
  await drawer.getByRole('button', { name: '关闭', exact: true }).click()

  // 整周下架
  await page.getByRole('button', { name: '整周下架' }).click()
  await page.locator('#sch-cancel-reason').fill('自动化测试下架')
  await page.getByRole('button', { name: '确认下架' }).click()
  await expect(page.locator('.sch-weekbar').getByText('已下架', { exact: true })).toBeVisible()
  await expect(card).toContainText('已取消')

  // 下架后可新建修订草稿（第 2 版），仍为草稿状态
  await page.getByRole('button', { name: '新建周计划' }).click()
  await page.locator('.sch-modal-panel').getByRole('button', { name: '新建草稿' }).click()
  await expect(page.locator('.sch-weekbar').getByText('第 2 版')).toBeVisible()
  await expect(page.locator('.sch-weekbar').getByText('草稿', { exact: true })).toBeVisible()
  await expect(page.locator('.sch-card-btn')).toHaveCount(0)
})

test('发布后患者端 R009 可查到同一医生、时段与费用', async ({ page }) => {
  // 取医院时区“明天”：既落在患者端 7 天日期条内，又保证时段尚未开始
  const targetDate = shanghaiDate(1)
  const { weekCode, weekday, month, day } = dateInfo(targetDate)
  const dayLabel = `${month}月${day}日`

  await loginAdmin(page)
  await page.goto(`/admin/scheduling?dept=201&week=${weekCode}`)
  await expect(page.getByRole('heading', { name: '周排班', level: 1 })).toBeVisible()
  await expect(page.locator('.sch-weeklabel')).toContainText(weekCode)

  // 等待周计划加载完成（骨架屏结束）后再判断是否需要新建草稿
  const createPlan = page.getByRole('button', { name: '新建周计划' })
  await expect(createPlan.or(page.locator('.sch-calendar'))).toBeVisible()
  // 目标周没有进行中的计划时先新建草稿
  if (await createPlan.count()) {
    await createPlan.first().click()
    await page.locator('.sch-modal-panel').getByRole('button', { name: '新建草稿' }).click()
  }
  await expect(page.locator('.sch-calendar')).toBeVisible()

  // 手工排班并发布：演示用户 3 · 上午 · 普通号 ¥10.00 · 15 分钟 · 容量 1
  await page.getByRole('button', { name: `添加 ${dayLabel} ${weekday} 上午 班次` }).click()
  const drawer = page.locator('.sch-drawer-panel')
  await expect(drawer.getByRole('heading', { name: '添加班次' })).toBeVisible()
  await drawer.getByRole('button', { name: '添加班次', exact: true }).click()
  await expect(drawer).toHaveCount(0)
  await page.getByRole('button', { name: '发布本周' }).click()
  await page.getByRole('button', { name: '确认发布' }).click()
  await expect(page.locator('.sch-weekbar').getByText('已发布', { exact: true })).toBeVisible()
  await expect(page.locator('.sch-card-btn')).toContainText('演示用户 3')

  // 切换患者账号，进入共用预约挂号页（R009）核对同一班次
  await page.evaluate(() => sessionStorage.clear())
  await page.goto('/login')
  await page.locator('#username').fill('demo_patient')
  await page.locator('#password').fill(process.env.CARELINK_DEMO_PASSWORD!)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page).toHaveURL(/home$/)
  await page.goto('/registration')
  await expect(page.getByRole('heading', { name: '预约挂号' })).toBeVisible()

  const dateResponse = page.waitForResponse(r =>
    r.url().includes('/api/v1/registration/schedules')
    && r.url().includes(`startDate=${targetDate}`)
    && r.request().method() === 'GET')
  await page.locator('.reg-date').filter({ hasText: new RegExp(`${month}[/月]${day}`) }).first().click()
  const response = await dateResponse
  expect(response.status()).toBe(200)
  const offers = (await response.json()).data.items as Array<{
    workDate: string
    doctorName: string
    departmentName: string
    registrationLevelName: string
    registrationFee: number
    slots: Array<{ available: boolean; startTime: string }>
  }>
  const offer = offers.find(o => o.workDate === targetDate && o.doctorName === '演示用户 3')
  expect(offer, '患者端 R009 应返回刚发布的班次').toBeTruthy()
  expect(offer!.departmentName).toBe('内科')
  expect(offer!.registrationLevelName).toBe('普通号')
  expect(offer!.registrationFee).toBe(10)
  expect(offer!.slots).toHaveLength(16)
  expect(offer!.slots[0].available).toBe(true)

  const offerCard = page.locator('.reg-cards > .reg-card')
    .filter({ hasText: '演示用户 3' })
    .filter({ hasText: targetDate })
  await expect(offerCard).toContainText('内科')
  await expect(offerCard).toContainText('内科一诊室')
  await expect(offerCard).toContainText('普通号')
  await expect(offerCard).toContainText('¥10.00')
  await expect(offerCard).toContainText(targetDate)
  await offerCard.getByRole('button', { name: '展开时段' }).click()
  const firstSlot = offerCard.locator('.reg-slot').first()
  await expect(firstSlot).toContainText('08:00')
  await expect(firstSlot).toBeEnabled()
  await firstSlot.click()
  await expect(page.locator('.reg-summary')).toContainText('演示用户 3')
  await expect(page.locator('.reg-summary')).toContainText('08:00–08:15')
  await expect(page.locator('.reg-summary')).toContainText('普通号')
  await expect(page.locator('.reg-summary')).toContainText('¥10.00')
})

test('管理员排班页面在 390px 下无整页横滚', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await loginAdmin(page)
  const overflow = () => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  await page.goto('/admin/scheduling/settings')
  await expect(page.getByRole('heading', { name: '排班基础设置', level: 1 })).toBeVisible()
  expect(await overflow()).toBeLessThanOrEqual(1)
  await page.goto('/admin/scheduling?dept=201&week=2027-W10')
  await expect(page.getByRole('heading', { name: '周排班', level: 1 })).toBeVisible()
  expect(await overflow()).toBeLessThanOrEqual(1)
})
