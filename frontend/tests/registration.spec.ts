import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function login(page: Page, username: string, password: string) {
  await page.goto('/login')
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.locator('.cl-shell')).toBeVisible()
}

test('患者新增本人建档、普通挂号下单、查看订单并退号', async ({ page }) => {
  // Match the public HTTP deployment, unlike localhost's secure context.
  await page.addInitScript(() => Object.defineProperty(crypto, 'randomUUID', { value: undefined }))
  const name = '页面测试' + randomUUID().slice(0, 4)
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/patients')
  await expect(page.getByRole('heading', { name: '就诊人管理' })).toBeVisible()

  await page.getByRole('button', { name: '新增本人 / 代办建档' }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.getByLabel('姓名', { exact: true }).fill(name)
  const birthDate = page.getByLabel('出生日期')
  const today = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Shanghai' }).format(new Date())
  await expect(birthDate).toHaveAttribute('max', today)
  const tomorrow = new Date(today)
  tomorrow.setUTCDate(tomorrow.getUTCDate() + 1)
  await birthDate.fill(tomorrow.toISOString().slice(0, 10))
  expect(await birthDate.evaluate((input: HTMLInputElement) => input.validity.rangeOverflow)).toBe(true)
  await birthDate.fill(today)
  expect(await birthDate.evaluate((input: HTMLInputElement) => input.checkValidity())).toBe(true)
  await birthDate.clear()
  await page.getByRole('dialog').getByRole('button', { name: '保存' }).click()
  await expect(page.getByText(name).first()).toBeVisible()

  await page.goto('/registration')
  await expect(page.getByRole('heading', { name: '预约挂号' })).toBeVisible()
  await expect(page.locator('.reg-card').first()).toBeVisible()
  const patientValue = await page.locator('.cl-picker option').filter({ hasText: name }).getAttribute('value')
  expect(patientValue).toBeTruthy()
  await page.locator('.cl-picker').selectOption(patientValue!)

  await page.getByRole('button', { name: '展开时段' }).first().click()
  const slot = page.locator('.reg-slot:not([disabled])').first()
  await expect(slot).toBeVisible()
  await slot.click()
  await expect(page.locator('.reg-summary')).toContainText('已选')
  await page.locator('.reg-summary').getByRole('button', { name: '确认预约' }).click()
  await expect(page.getByRole('dialog')).toContainText('确认预约')

  const orderResponse = page.waitForResponse(r =>
    r.url().endsWith('/api/v1/registration/orders') && r.request().method() === 'POST')
  await page.locator('.reg-modal').getByRole('button', { name: '确认预约' }).click()
  const response = await orderResponse
  expect(response.status()).toBe(201)
  const order = (await response.json()).data
  expect(order.registrationId).toBeTruthy()

  await page.goto('/orders/' + order.registrationId)
  await expect(page.getByRole('heading', { name: '挂号详情' })).toBeVisible()
  await expect(page.getByText('待缴费').first()).toBeVisible()
  await expect(page.getByText('普通号').first()).toBeVisible()

  page.on('dialog', async dialog => {
    if (dialog.type() === 'prompt') await dialog.accept('自动化测试退号')
    else await dialog.accept()
  })
  await page.getByRole('button', { name: '退号' }).click()
  await expect(page.getByText('已取消').first()).toBeVisible({ timeout: 15000 })

  await page.goto('/orders')
  await expect(page.getByRole('heading', { name: '我的挂号' })).toBeVisible()
  await expect(page.locator('.reg-card').first()).toBeVisible()
})

test('患者端 390px 预约挂号页无整页横滚', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/registration')
  await expect(page.getByRole('heading', { name: '预约挂号' })).toBeVisible()
  await expect(page.locator('.reg-card').first()).toBeVisible()
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  expect(overflow).toBeLessThanOrEqual(1)
})

test('消息中心、医生门诊列表与管理员关系审核页面可访问', async ({ page }) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/messages')
  await expect(page.getByRole('heading', { name: '消息中心' })).toBeVisible()
  await expect(page.getByRole('button', { name: /全部/ }).first()).toBeVisible()

  await page.evaluate(() => sessionStorage.clear())
  await login(page, 'demo_doctor', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/clinic/visits')
  await expect(page.getByRole('heading', { name: '门诊列表' })).toBeVisible()
  await expect(page.getByText('当日预约')).toBeVisible()
  await expect(page.getByText('待审核加号申请', { exact: false })).toBeVisible()

  await page.evaluate(() => sessionStorage.clear())
  await login(page, 'demo_admin', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/admin/patient-relations')
  await expect(page.getByRole('heading', { name: '关系审核' })).toBeVisible()
  await expect(page.getByText('暂无待核验的关系申请')).toBeVisible()
})
