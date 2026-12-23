import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function login(page: Page, username: string, password: string) {
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name:'登录', exact:true }).click()
  await expect(page.getByRole('heading', { name:'个人信息' })).toBeVisible()
}

test('患者注册、登录、刷新、越权拦截、修改密码及退出', async ({ page }) => {
  const name = 'web_' + randomUUID().slice(0,8)
  const pass = randomUUID()
  const next = randomUUID()
  await page.goto('/')
  await expect(page.getByRole('heading',{name:'欢迎登录'})).toBeVisible()
  if (process.env.CARELINK_SHOTS) {
    await page.screenshot({path:process.env.CARELINK_SHOTS + '/login.png'})
  }
  await page.getByText('注册患者账号').click()
  await page.locator('#username').fill(name)
  await page.locator('#password').fill(pass)
  await page.getByRole('button', { name: '注册账号' }).click()
  await expect(page).toHaveURL(/login$/)
  await login(page,name,pass)
  await page.reload()
  await expect(page.getByText('患者',{exact:true})).toBeVisible()
  await page.goto('/roles')
  await expect(page.getByRole('heading', {name:'个人信息'})).toBeVisible()
  await page.getByText('修改密码').click()
  await page.locator('#current').fill(pass)
  await page.locator('#next').fill(next)
  await page.locator('#confirm').fill(next)
  await page.getByText('保存并重新登录').click()
  await expect(page).toHaveURL(/login$/)
  await login(page,name,next)
  await page.getByText('退出登录').click()
  await expect(page).toHaveURL(/login$/)
})

test('移动端管理员可查看 11 个角色', async ({ page }) => {
  await page.setViewportSize({ width:390, height:844 })
  await page.goto('/login')
  await expect(page.getByRole('heading',{name:'欢迎登录'})).toBeVisible()
  if (process.env.CARELINK_SHOTS) {
    await page.screenshot({path:process.env.CARELINK_SHOTS + '/mobile.png'})
  }
  await login(page,'demo_admin',process.env.CARELINK_DEMO_PASSWORD!)
  await page.getByText('角色目录').click()
  await expect(page.locator('tbody tr')).toHaveCount(11)
  await expect(page.locator('body')).toHaveJSProperty('scrollWidth', 390)
})
