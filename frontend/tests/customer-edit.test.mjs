import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import vm from 'node:vm'
import ts from 'typescript'
import * as vue from 'vue'
import axios from 'axios'
const customerTypes = { exports: {} }
vm.runInNewContext(ts.transpileModule(fs.readFileSync(new URL('../src/types/customer.ts', import.meta.url), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText, customerTypes)
const flush = () => new Promise(resolve => setImmediate(resolve))
function setup(fail = false) {
 const props = vue.reactive({ modelValue: false, customerId: '9223372036854775806' })
 const calls = [], events = []
 const script = fs.readFileSync(new URL('../src/components/business/customer/CustomerFormDialog.vue', import.meta.url), 'utf8').match(/<script setup lang="ts">([\s\S]*?)<\/script>/)[1]
 const context = { exports: {}, defineProps: () => props, defineEmits: () => (...args) => events.push(args),
  require: name => name === 'vue' ? vue : name === 'axios' ? { default: axios } : name === '@/types/customer' ? customerTypes.exports : name === 'element-plus' ? { ElMessage: { success() {}, error() {} } } : name === '@/api/customer' ? {
   getCustomerDetail: async () => ({ data: { customerName: 'Current', customerType: 'ENTERPRISE', status: 'ACTIVE', version: 4 } }),
   updateCustomer: async (...args) => { calls.push(args); if(fail) throw { isAxiosError: true, response: { status: 409, data: { code: fail === true ? 'CUSTOMER_UPDATE_CONFLICT' : fail } } } },
   createCustomer: async () => { if (fail) throw { isAxiosError: true, response: { status: 409, data: { code: fail } } }; throw Error('must not create') }
  } : { detailError: () => 'error' }
 }
 const compiled = ts.transpileModule(script + '\n;globalThis.state = { form, formRef, submitting, conflict, handleSubmit };', { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
 vm.runInNewContext(compiled, context)
 props.modelValue = true
 return { props, calls, events, state: context.state }
}
test('edit loads latest version and submits whitelist, then closes and emits success', async () => {
 const { calls, events, state } = setup(); await flush()
 state.formRef.value = { validate: async () => true, clearValidate() {} }
 assert.equal(state.form.customerName, 'Current')
 state.form.customerName = 'Edited'
 await state.handleSubmit()
 assert.equal(calls[0][0], '9223372036854775806'); assert.equal(calls[0][1].version, 4)
 assert.equal(calls[0][1].customerName, 'Edited'); assert.equal('ownerId' in calls[0][1], false)
 assert.ok(events.some(e => e[0] === 'success')); assert.ok(events.some(e => e[0] === 'update:modelValue' && e[1] === false))
})
test('version conflict preserves input and does not emit success', async () => {
 const { events, state } = setup(true); await flush()
 state.formRef.value = { validate: async () => true, clearValidate() {} }
 state.form.customerName = 'Keep my changes'; await state.handleSubmit()
 assert.equal(state.form.customerName, 'Keep my changes'); assert.equal(state.conflict.value, true)
 assert.equal(events.some(e => e[0] === 'success'), false)
})

test('list edit entry selects customer and successful save refreshes detail and list', () => {
 const source = fs.readFileSync(new URL('../src/views/business/Customer.vue', import.meta.url), 'utf8')
 const handler = source.match(/const handleEdit = [\s\S]*?(?=\nonMounted)/)[0]
 const context = { editCustomerId: vue.ref(), createDialogVisible: vue.ref(false) }
 vm.runInNewContext(ts.transpileModule(handler + '\n;handleEdit({id:"9223372036854775806"})', { compilerOptions: { target: ts.ScriptTarget.ES2022 } }).outputText, context)
 assert.equal(context.editCustomerId.value, '9223372036854775806'); assert.equal(context.createDialogVisible.value, true)
 assert.match(source, /detailRefreshKey.value\+\+/); assert.match(source, /await loadCustomers\(\)/)
 assert.match(source, /requestVersion !== listRequestVersion/)
})

test('enum options use the same values and labels as display mappings', () => {
 for (const prefix of ['CUSTOMER_TYPE', 'CUSTOMER_LEVEL', 'CUSTOMER_STATUS']) {
  const labels = customerTypes.exports[prefix + '_LABELS']
  const options = customerTypes.exports[prefix + '_OPTIONS']
  assert.equal(options.length, Object.keys(labels).length)
  for (const option of options) assert.equal(option.label, labels[option.value])
 }
})
test('pending validation prevents duplicate save requests', async () => {
 const { state, calls } = setup(); await flush()
 let resolveValidation
 state.formRef.value = { validate: () => new Promise(resolve => { resolveValidation = resolve }), clearValidate() {} }
 const first = state.handleSubmit()
 await state.handleSubmit()
 resolveValidation(true); await first
 assert.equal(calls.length, 1)
})

test('unrelated edit conflict does not lock the form as a version conflict', async () => {
 const { state } = setup('OTHER_CONFLICT'); await flush()
 state.formRef.value = { validate: async () => true, clearValidate() {} }
 state.form.customerName = 'Keep input'; await state.handleSubmit()
 assert.equal(state.conflict.value, false); assert.equal(state.form.customerName, 'Keep input')
})
test('create number conflict does not show an edit reload state', async () => {
 const { state, props, events } = setup('CUSTOMER_NUMBER_CONFLICT')
 props.customerId = undefined; await flush()
 state.formRef.value = { validate: async () => true, clearValidate() {} }
 state.form.customerName = 'New customer'; await state.handleSubmit()
 assert.equal(state.conflict.value, false); assert.equal(state.form.customerName, 'New customer')
 assert.equal(events.some(e => e[0] === 'success'), false)
})
