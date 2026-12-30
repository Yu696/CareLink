import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function login(page: Page, username: string, password: string) {
  await page.goto('/login')
  await page.locator('#username').fill(username)
  await page.locator('#password').fill(password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await expect(page.locator('.cl-shell')).toBeVisible()
}

test('管理员维护科室、医生（含执业关系与门诊资格）和护士档案', async ({ page }) => {
  const suffix = randomUUID().slice(0, 6)
  page.on('dialog', d => void d.accept())
  await login(page, 'demo_admin', process.env.CARELINK_DEMO_PASSWORD!)

  // 科室：新增、编辑、停用、启用
  await page.goto('/admin/departments')
  await expect(page.getByRole('heading', { name: '科室管理' })).toBeVisible()
  await expect(page.getByRole('cell', { name: '内科', exact: true })).toBeVisible()
  await page.getByRole('button', { name: '新增科室' }).click()
  const deptForm = page.getByRole('dialog')
  await expect(deptForm.getByRole('heading', { name: '新增科室' })).toBeVisible()
  await deptForm.getByRole('button', { name: '保存' }).click()
  await expect(deptForm.getByText('请输入科室编码')).toBeVisible()
  await expect(deptForm.getByText('请输入科室名称')).toBeVisible()
  const deptName = '测试科室' + suffix
  await deptForm.getByLabel('科室编码').fill('T' + suffix)
  await deptForm.getByLabel('科室名称').fill(deptName)
  await deptForm.getByLabel('关键词').fill('测试，自动化')
  await deptForm.getByLabel('排序').fill('90')
  await deptForm.getByRole('button', { name: '保存' }).click()
  const deptRow = page.locator('tr', { hasText: deptName })
  await expect(deptRow).toBeVisible()
  await expect(deptRow.locator('.st-tag', { hasText: '测试' })).toBeVisible()
  await expect(deptRow.locator('.st-tag', { hasText: '自动化' })).toBeVisible()

  await deptRow.getByRole('button', { name: '编辑' }).click()
  await deptForm.getByLabel('科室名称').fill(deptName + '改')
  await deptForm.getByRole('button', { name: '保存' }).click()
  const editedDeptRow = page.locator('tr', { hasText: deptName + '改' })
  await expect(editedDeptRow).toBeVisible()
  await editedDeptRow.getByRole('button', { name: '停用' }).click()
  await expect(editedDeptRow.locator('.st-tag.off')).toHaveText('停用')
  await editedDeptRow.getByRole('button', { name: '启用' }).click()
  await expect(editedDeptRow.locator('.st-tag.ok').first()).toHaveText('启用')

  // 医生：选择已有账号新增档案与执业关系
  await page.goto('/admin/doctors')
  await expect(page.getByRole('heading', { name: '医生管理' })).toBeVisible()
  await expect(page.locator('tbody tr').first()).toBeVisible()
  await page.getByRole('button', { name: '新增医生' }).click()
  const doctorForm = page.getByRole('dialog', { name: /医生/ })
  await expect(doctorForm.getByRole('heading', { name: '新增医生档案' })).toBeVisible()
  const accountSelect = doctorForm.locator('select[aria-label="关联账号"]')
  await expect(accountSelect.locator('option[value="1004"]')).toHaveCount(1)
  await accountSelect.selectOption('1004')
  const employeeNo = 'E' + suffix
  await doctorForm.getByLabel('工号').fill(employeeNo)
  await doctorForm.getByLabel('性别').selectOption('FEMALE')
  await doctorForm.getByLabel('职称').fill('主治医师')
  await doctorForm.getByLabel('专长标签').fill('影像, 检验')
  const deptChecks = doctorForm.locator('.st-checks').first().locator('label.st-check', { hasText: '内科' }).locator('input')
  await deptChecks.check()
  const outpatientChecks = doctorForm.locator('.st-checks').last().locator('label.st-check', { hasText: '内科' }).locator('input')
  await outpatientChecks.check()
  await doctorForm.getByRole('button', { name: '保存' }).click()
  const doctorRow = page.locator('tbody tr', { hasText: employeeNo })
  await expect(doctorRow).toBeVisible()
  await expect(doctorRow).toContainText('内科')
  await expect(doctorRow.locator('.st-tag.ok').first()).toContainText('主')
  await expect(doctorRow.locator('.st-tag.ok').first()).toContainText('门诊')

  // 执业关系抽屉：保存已有关系
  await doctorRow.getByRole('button', { name: '执业关系' }).click()
  const relationDialog = page.getByRole('dialog', { name: '编辑执业关系' })
  await expect(relationDialog).toBeVisible()
  await expect(relationDialog.locator('.row', { hasText: '内科' }).locator('input[type=checkbox]').first()).toBeChecked()
  await relationDialog.getByRole('button', { name: '保存' }).click()
  await expect(relationDialog).toBeHidden()

  // 编辑医生资料
  await doctorRow.getByRole('button', { name: '编辑资料' }).click()
  await expect(doctorForm.getByRole('heading', { name: '编辑医生资料' })).toBeVisible()
  await doctorForm.getByLabel('职称').fill('副主任医师')
  await doctorForm.getByRole('button', { name: '保存' }).click()
  await expect(doctorForm).toBeHidden()
  await doctorRow.getByRole('button', { name: '编辑资料' }).click()
  await expect(doctorForm.getByLabel('职称')).toHaveValue('副主任医师')
  await doctorForm.getByRole('button', { name: '取消' }).click()

  // 医生状态更新
  await doctorRow.locator('select[aria-label="修改医生状态"]').selectOption('INACTIVE')
  await doctorRow.getByRole('button', { name: '更新' }).click()
  await expect(doctorRow.locator('.st-tag.off')).toHaveText('停用')
  await doctorRow.locator('select[aria-label="修改医生状态"]').selectOption('ACTIVE')
  await doctorRow.getByRole('button', { name: '更新' }).click()
  await expect(doctorRow.locator('.st-tag.ok').last()).toHaveText('在职')

  // 护士：复用列表与抽屉布局，不包含医生门诊资格字段
  await page.goto('/admin/nurses')
  await expect(page.getByRole('heading', { name: '护士管理' })).toBeVisible()
  await page.getByRole('button', { name: '新增护士' }).click()
  const nurseDialog = page.getByRole('dialog', { name: '新增护士档案' })
  await expect(nurseDialog).toBeVisible()
  await expect(nurseDialog.getByText('门诊资格')).toHaveCount(0)
  await expect(nurseDialog.locator('select').first().locator('option[value="1007"]')).toHaveCount(1)
  await nurseDialog.locator('select').first().selectOption('1007')
  const nurseNo = 'N' + suffix
  await nurseDialog.getByLabel('工号').fill(nurseNo)
  await nurseDialog.getByLabel('所属科室（科室名称来自科室表，不等同于病区）').selectOption('201')
  await nurseDialog.getByLabel('岗位类型').selectOption('OUTPATIENT')
  await nurseDialog.getByLabel('职称').fill('护师')
  await nurseDialog.getByRole('button', { name: '保存' }).click()
  const nurseRow = page.locator('tbody tr', { hasText: nurseNo })
  await expect(nurseRow).toBeVisible()
  await expect(nurseRow).toContainText('内科')
  await expect(nurseRow).toContainText('门诊')

  await nurseRow.getByRole('button', { name: '编辑' }).click()
  const editNurse = page.getByRole('dialog', { name: '编辑护士档案' })
  await expect(editNurse.getByText('档案不允许改绑账号')).toBeVisible()
  await editNurse.getByLabel('岗位类型').selectOption('BOTH')
  await editNurse.getByRole('button', { name: '保存' }).click()
  await expect(nurseRow).toContainText('门诊+住院')
  await nurseRow.locator('select[aria-label="修改护士状态"]').selectOption('LEFT')
  await nurseRow.getByRole('button', { name: '更新' }).click()
  await expect(nurseRow.locator('.st-tag.danger')).toHaveText('离职')
})

test('医生查看本人档案与执业科室，患者不能访问管理页', async ({ page }) => {
  await login(page, 'demo_doctor', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/clinic/profile')
  await expect(page.getByRole('heading', { name: '医生档案' })).toBeVisible()
  await expect(page.getByText('TEST-01').first()).toBeVisible()
  await expect(page.getByText('内科').first()).toBeVisible()
  await expect(page.getByText('主科室').first()).toBeVisible()
  await expect(page.getByText('已开启').first()).toBeVisible()

  await page.evaluate(() => sessionStorage.clear())
  await login(page, 'demo_patient', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/admin/doctors')
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('heading', { name: '医生管理' })).toHaveCount(0)
})

test('管理端 390px 下列表区域可横滚而不整页溢出', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 })
  await login(page, 'demo_admin', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/admin/doctors')
  await expect(page.getByRole('heading', { name: '医生管理' })).toBeVisible()
  await expect(page.locator('tbody tr').first()).toBeVisible()
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  expect(overflow).toBeLessThanOrEqual(1)
})

test('管理端 1440px 页面无整页横滚', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 })
  await login(page, 'demo_admin', process.env.CARELINK_DEMO_PASSWORD!)
  for (const [path, title] of [
    ['/admin/departments', '科室管理'],
    ['/admin/doctors', '医生管理'],
    ['/admin/nurses', '护士管理'],
  ] as const) {
    await page.goto(path)
    await expect(page.getByRole('heading', { name: title })).toBeVisible()
    await expect(page.locator('.st-page .st-skeleton')).toHaveCount(0)
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    expect(overflow).toBeLessThanOrEqual(1)
  }
})

test('账号管理新建医生账号后，医生管理可关联建档并设置门诊资格', async ({ page }) => {
  const suffix = randomUUID().slice(0, 6)
  page.on('dialog', d => void d.accept())
  await login(page, 'demo_admin', process.env.CARELINK_DEMO_PASSWORD!)
  await page.goto('/users')
  await expect(page.getByRole('heading', { name: '账号管理' })).toBeVisible()
  await page.getByRole('button', { name: '新增账号' }).click()
  const username = 'doc_' + suffix
  await page.getByLabel('登录账号').fill(username)
  await page.getByLabel('姓名', { exact: true }).fill('新医生' + suffix)
  await page.getByLabel('新密码').fill('Test-pass-' + suffix)
  // 角色顺序：ADMIN、PATIENT、DOCTOR…；仅授予临床医生角色
  await page.getByRole('checkbox').nth(2).check()
  await page.getByRole('button', { name: '保存' }).click()
  await page.getByLabel('账号或姓名').fill(username)
  await page.getByRole('button', { name: '查询' }).click()
  await expect(page.getByText(username)).toBeVisible()

  await page.goto('/admin/doctors')
  await expect(page.getByRole('heading', { name: '医生管理' })).toBeVisible()
  await page.getByRole('button', { name: '新增医生' }).click()
  const doctorForm = page.getByRole('dialog', { name: /医生/ })
  const accountSelect = doctorForm.locator('select[aria-label="关联账号"]')
  const option = accountSelect.locator('option', { hasText: username })
  await expect(option).toHaveCount(1)
  const userId = await option.getAttribute('value')
  expect(userId).toBeTruthy()
  await accountSelect.selectOption(userId!)
  const employeeNo = 'S' + suffix
  await doctorForm.getByLabel('工号').fill(employeeNo)
  await doctorForm.getByLabel('性别').selectOption('MALE')
  await doctorForm.locator('.st-checks').first().locator('label.st-check', { hasText: '内科' }).locator('input').check()
  await doctorForm.locator('.st-checks').last().locator('label.st-check', { hasText: '内科' }).locator('input').check()
  await doctorForm.getByRole('button', { name: '保存' }).click()
  await expect(doctorForm).toBeHidden()
  const row = page.locator('tbody tr', { hasText: employeeNo })
  await expect(row).toBeVisible()
  await expect(row).toContainText(userId!)
  await expect(row).toContainText('临床医生')
  await expect(row.locator('.st-tag.ok').first()).toContainText('主')
  await expect(row.locator('.st-tag.ok').first()).toContainText('门诊')
})
