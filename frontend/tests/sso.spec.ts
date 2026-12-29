import { expect, test, type Page } from '@playwright/test'

const code = 'a'.repeat(43)
const destinations = {
  exam: 'https://li.test/exam/login.html',
  pharmacy: 'https://li.test:8443/pharmacy/login.html',
  outpatient: 'http://shen.test:8080/auth/callback',
}
type Target = keyof typeof destinations

async function signIn(page: Page, targets: Target[], failOnce = false) {
  await page.route('**/api/v1/auth/sso/targets', route =>
    route.fulfill({ json: { code: 200, data: targets } }))
  await page.route('**/api/v1/auth/sso/code', route => {
    if (failOnce) {
      failOnce = false
      return route.fulfill({ status: 403, json: { message: '岗位已变化' } })
    }
    const target = route.request().postDataJSON().target as Target
    return route.fulfill({ json: { code: 200, data: { target, callback: destinations[target], code, expiresIn: 60 } } })
  })
  for (const url of Object.values(destinations)) {
    await page.route(url + '?**', route => route.fulfill({ contentType: 'text/html', body: '工作台已接收' }))
  }
  await page.goto('/login?redirect=https://untrusted.test')
  await page.fill('#username', 'demo_doctor')
  await page.fill('#password', process.env.CARELINK_DEMO_PASSWORD!)
  await page.getByRole('button', { name: '登录', exact: true }).click()
}

test('单工作台自动跳转，只携带一次性码和岗位', async ({ page }) => {
  await signIn(page, ['exam'])
  await expect(page).toHaveURL(destinations.exam + '?code=' + code + '&target=exam')
})

test('多岗位手动选择，签发失败后可重新操作', async ({ page }) => {
  await signIn(page, ['outpatient', 'pharmacy'], true)
  await expect(page.getByRole('heading', { name: '选择工作台' })).toBeVisible()
  await page.getByRole('button', { name: '门诊工作台' }).click()
  await expect(page.getByRole('alert')).toContainText('岗位已变化')
  await page.getByRole('button', { name: '药房工作台' }).click()
  await expect(page).toHaveURL(destinations.pharmacy + '?code=' + code + '&target=pharmacy')
})
