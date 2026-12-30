import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

interface CreatedOrder {
  registrationId: string
  payOrderNo: string
  orderNo: string
}

async function login(page: Page, username: string, password: string) {
  await page.goto('/login')
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.locator('.cl-shell')).toBeVisible()
}

/** 新建本人就诊人并完成普通挂号下单，返回挂号单与缴费单号。 */
async function createRegistrationOrder(page: Page): Promise<CreatedOrder> {
  const name = '缴费测试' + randomUUID().slice(0, 4)
  await page.goto('/patients')
  await expect(page.getByRole('heading', { name: '就诊人管理' })).toBeVisible()
  await page.getByRole('button', { name: '新增本人 / 代办建档' }).click()
  await expect(page.getByRole('dialog')).toBeVisible()
  await page.getByLabel('姓名', { exact: true }).fill(name)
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
  expect(order.payOrderNo).toBeTruthy()
  return order as CreatedOrder
}

test('首页进入缴费中心，按类型与状态查到本账号挂号单', async ({ page }) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const order = await createRegistrationOrder(page)
  await page.goto('/home')
  await page.getByRole('link', {name:'查看缴费单'}).click()
  await page.getByLabel('费用类型').selectOption('REGISTRATION')
  await page.getByLabel('缴费状态').selectOption('PENDING_PAYMENT')
  await page.locator('article').filter({hasText:order.orderNo}).getByText('去缴费').click()
  await expect(page).toHaveURL('/pay/' + order.payOrderNo)
  await expect(page.getByRole('button', { name: /确认模拟支付/ })).toBeVisible()
})

for (const exam of [true, false]) {
  test(exam ? '检查分项缴费后手动签到，失败可重试' : '处方付费后不再重复签到', async ({page}) => {
    await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
    const order = {payOrderNo:'TEST', bizType:exam ? 'EXAM_ORDER' : 'PRESCRIPTION', bizOrderNo:'B1',
      title:'测试缴费', amount:20, paidAmount:0, refundedAmount:0, status:'PENDING_PAYMENT',
      selfPatient:true, checkInEnabled:true, items:['501','502'].map(sourceId => ({
        sourceId, itemName:'项目' + sourceId, itemType:exam ? 'EXAM_FEE' : 'DRUG_FEE', unitPrice:10, quantity:1, amount:10,
      }))}
    const paths: string[] = []
    await page.route('**/api/v1/pay/orders/TEST**', route => {
      const url = new URL(route.request().url())
      if (url.pathname.endsWith('/pay')) Object.assign(order, {status:'PAID', paidAmount:20})
      if (url.pathname.endsWith('/check-in')) {
        paths.push(route.request().method() + url.search)
        return route.fulfill({json:paths.length === 1 ? {code:42504,message:'签到未确认'} :
          {code:200,data:{checkInStatus:'CHECKED_IN',checkedInAt:'2026-12-29T01:00:00Z'}}})
      }
      return route.fulfill({json:{code:200,data:order}})
    })
    await page.goto('/pay/TEST')
    await page.getByRole('button', {name:/确认模拟支付/}).click()
    if (!exam) {
      await expect(page.getByText('支付已完成，无需再次支付。')).toBeVisible()
      await expect(page.getByRole('button',{name:/签到/})).toHaveCount(0)
      expect(paths).toEqual([])
      return
    }
    const buttons = page.getByRole('button', {name:'检查签到'})
    await expect(buttons).toHaveCount(2)
    expect(paths).toEqual([])
    await buttons.last().click()
    await expect(page.getByText('重新签到')).toBeVisible()
    await page.getByText('重新签到').click()
    await expect(page.getByText(/已签到 ·/)).toBeVisible()
    await expect(buttons).toHaveCount(1)
    expect(paths).toEqual(Array(2).fill('POST?sourceId=502'))
  })
}

test('门诊开方后本人签到，药房建单后才能缴费', async ({page}) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const rx = {prescriptionNo:'RX-301', pharmacyStatus:'CONFIRMED', totalAmount:20}
  let count = 0
  await page.route('**/api/v1/registration/orders/307**', route => {
    const path = new URL(route.request().url()).pathname
    let data: unknown = {registrationId:'307',status:'VISITED',patientId:'2001',payStatus:'PAID',registrationFee:10}
    if (path.endsWith('/prescriptions')) data=[rx]
    if (path.endsWith('/prescriptions/RX-301/check-in') && route.request().method()==='POST') {
      count++
      rx.pharmacyStatus='CHECKED_IN'
      data={checkInStatus:'CHECKED_IN',checkedInAt:'2026-12-30T01:00:00Z'}
    }
    return route.fulfill({json:{code:200,data}})
  })
  await page.goto('/orders/307')
  await expect(page.getByText('处方 RX-301')).toBeVisible()
  await expect(page.getByText('缴纳药费')).toHaveCount(0)
  await page.getByRole('button',{name:'药房签到',exact:true}).click()
  await expect(page.getByText('已签到，等待药师处理')).toBeVisible()
  await expect(page.getByRole('button',{name:'药房签到'})).toHaveCount(0)
  expect(count).toBe(1)
  Object.assign(rx,{pharmacyStatus:'WAIT_PAY',payOrderNo:'BILL-1',payStatus:'PENDING_PAYMENT'})
  await page.getByText('刷新处方').click()
  await expect(page.getByText('缴纳药费')).toHaveAttribute('href','/pay/BILL-1')
})

test('挂号订单进入收银台、模拟支付后回挂号详情并展示结果，刷新可恢复（桌面 1440px）', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const order = await createRegistrationOrder(page)

  // 从挂号详情点击“去缴费”进入收银台
  await page.goto('/orders/' + order.registrationId)
  await expect(page.getByRole('heading', { name: '挂号详情' })).toBeVisible()
  await page.getByRole('link', { name: '去缴费' }).click()
  await expect(page).toHaveURL(new RegExp('/pay/' + order.payOrderNo + '\\?registrationId=' + order.registrationId))
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  await expect(page.locator('.pay-amount')).toHaveText('¥10.00')
  await expect(page.locator('.pay-tag')).toHaveText('待缴费')
  const payButton = page.getByRole('button', { name: '确认模拟支付 ¥10.00' })
  await expect(payButton).toBeVisible()

  const payResponse = page.waitForResponse(r =>
    r.url().endsWith('/api/v1/pay/orders/' + order.payOrderNo + '/pay') && r.request().method() === 'POST')
  await payButton.click()
  expect((await payResponse).status()).toBe(200)

  // 支付成功后回查挂号单并回到杰的挂号详情
  await expect(page).toHaveURL(new RegExp('/orders/' + order.registrationId + '$'))
  await expect(page.getByRole('heading', { name: '挂号详情' })).toBeVisible()
  await expect(page.getByText('预约成功').first()).toBeVisible()
  await expect(page.getByText('已缴费').first()).toBeVisible()

  // 刷新收银台可恢复已支付结果，不再显示支付按钮
  await page.goto('/pay/' + order.payOrderNo)
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  await expect(page.locator('.pay-tag')).toHaveText('已支付')
  await expect(page.getByRole('button', { name: /模拟支付/ })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: '支付流水' })).toBeVisible()
  await expect(page.getByRole('link', { name: '返回首页' })).toBeVisible()
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  expect(overflow).toBeLessThanOrEqual(1)
})

test('没有缴费单号时可按业务单号找回缴费单（OP-10）', async ({ page }) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const order = await createRegistrationOrder(page)
  await page.goto('/pay/PAY-NOT-EXIST')
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  await expect(page.getByRole('alert')).toContainText('缴费单不存在')

  await page.getByRole('button', { name: '没有缴费单号？按业务单号找回' }).click()
  await expect(page.getByRole('heading', { name: '按业务单号找回缴费单' })).toBeVisible()
  await page.getByRole('button', { name: '找回', exact: true }).click()
  await expect(page.getByText('请输入业务单号')).toBeVisible()
  await page.getByLabel('业务类型').selectOption('REGISTRATION')
  await page.getByLabel('业务单号').fill(order.orderNo)
  await page.getByRole('button', { name: '找回', exact: true }).click()
  await expect(page).toHaveURL(new RegExp('/pay/' + order.payOrderNo + '$'))
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  await expect(page.locator('.pay-tag')).toHaveText('待缴费')
  await expect(page.getByRole('button', { name: /确认模拟支付/ })).toBeVisible()
})

test('挂号支付后退号，收银台只读展示退款结果', async ({ page }) => {
  page.on('dialog', d => void d.accept())
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const order = await createRegistrationOrder(page)
  await page.goto('/pay/' + order.payOrderNo + '?registrationId=' + order.registrationId)
  await page.getByRole('button', { name: /确认模拟支付/ }).click()
  await expect(page).toHaveURL(new RegExp('/orders/' + order.registrationId + '$'))
  await expect(page.getByRole('heading', { name: '挂号详情' })).toBeVisible()
  await page.getByRole('button', { name: '退号' }).click()
  await expect(page.getByText('已取消').first()).toBeVisible()

  await page.goto('/pay/' + order.payOrderNo)
  await expect(page.locator('.pay-tag')).toHaveText('已退款')
  await expect(page.getByRole('heading', { name: '退款信息' })).toBeVisible()
  await expect(page.locator('.pay-meta dd', { hasText: 'REF' })).toBeVisible()
  await expect(page.getByText('缴费单已全额退款，退款结果以原缴费单为准。')).toBeVisible()
  await expect(page.getByRole('button', { name: /模拟支付/ })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /退款|撤单/ })).toHaveCount(0)
})

test('支付请求网络中断时不标记成功，可手动重新查询并再次支付', async ({ page }) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  const order = await createRegistrationOrder(page)
  await page.goto('/pay/' + order.payOrderNo + '?registrationId=' + order.registrationId)
  const pattern = '**/api/v1/pay/orders/*/pay'
  await page.route(pattern, route => route.abort())
  await page.getByRole('button', { name: /确认模拟支付/ }).click()
  await expect(page.getByRole('alert')).toContainText('暂时无法连接服务')
  await expect(page.locator('.pay-tag')).toHaveText('待缴费')
  await expect(page.getByRole('heading', { name: '支付流水' })).toHaveCount(0)
  await page.unroute(pattern)

  await page.getByRole('button', { name: '重新查询' }).click()
  await expect(page.getByRole('alert')).toHaveCount(0)
  await expect(page.locator('.pay-tag')).toHaveText('待缴费')
  await page.getByRole('button', { name: /确认模拟支付/ }).click()
  await expect(page).toHaveURL(new RegExp('/orders/' + order.registrationId + '$'))
  await expect(page.getByRole('heading', { name: '挂号详情' })).toBeVisible()
})

test('收银台查询不存在的缴费单给出提示并可重新查询', async ({ page }) => {
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/pay/PAY-NOT-EXIST')
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  await expect(page.getByRole('alert')).toContainText('缴费单不存在')
  await expect(page.getByRole('button', { name: '重新查询' })).toBeVisible()
})

test('患者端 390px 收银台无整页横滚', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/pay/PAY-NOT-EXIST')
  await expect(page.getByRole('heading', { name: '收银台' })).toBeVisible()
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  expect(overflow).toBeLessThanOrEqual(1)
})
