/* Development-only exporter for fictional Demo data. No enterprise source files are read. */
const fs = require('fs');
const vm = require('vm');
const path = require('path');

const demoHtml = process.argv[2] || process.env.DEMO_HTML || '../生产调度系统Demo/index.html';
const output = process.argv[3] || path.join(__dirname, '../src/test/resources/demo-golden.json');
const html = fs.readFileSync(demoHtml, 'utf8');
const script = html.match(/<script>([\s\S]*?)<\/script>/)[1];
const sandboxModule = {exports: {}};
vm.runInNewContext(script, {module: sandboxModule, console});
const C = sandboxModule.exports;

function isoMinute(value) {
  return value == null ? null : C.fmtDateInput(value);
}

function taskView(task) {
  return {
    orderKey: task.orderId,
    opIndex: task.opIndex,
    machineCode: task.machineId,
    personCode: task.personId,
    startAt: isoMinute(task.start),
    endAt: isoMinute(task.end),
    durationMinutes: task.duration,
    standardDurationMinutes: task.standardDuration ?? task.duration,
    qty: task.qty,
    preferred: !!task.preferred,
    alt: !!task.alt,
    unassigned: !!task.unassigned
  };
}

function resultView(result) {
  return {
    metrics: {
      total: result.metrics.total,
      active: result.metrics.active,
      onTime: result.metrics.onTime,
      onTimeRate: result.metrics.onTimeRate,
      late: result.metrics.late,
      due3: result.metrics.due3,
      due7: result.metrics.due7,
      prepAlertCount: result.metrics.prepAlertCount,
      bottleneckCount: result.metrics.bottleneckCount,
      altTasks: result.metrics.altTasks,
      totalTasks: result.metrics.totalTasks,
      totalScheduled: result.metrics.totalScheduled
    },
    tasks: result.tasks.map(taskView),
    orders: result.orderResults.map(order => ({
      orderKey: order.id,
      remaining: order.remaining,
      completionAt: isoMinute(order.completion),
      lateMinutes: order.lateMin,
      risk: order.risk
    })),
    machineLoads: result.machineLoads.map(load => ({
      code: load.id,
      capacityMinutes: load.capacity,
      scheduledMinutes: load.scheduled,
      utilization: load.utilization
    })),
    peopleLoads: result.peopleLoads.map(load => ({
      code: load.id,
      capacityMinutes: load.capacity,
      scheduledMinutes: load.scheduled,
      utilization: load.utilization
    }))
  };
}

const baseOrders = C.initialOrders();
const initialDown = C.initialDown();
const base = C.scheduleAll(baseOrders, {down: initialDown, leave: [], dailyHours: 20});

const urgent = JSON.parse(JSON.stringify(baseOrders[0]));
Object.assign(urgent, {
  id: 'DEMO-URGENT', orderNo: 'SO-URGENT', product: '急件 支座', qty: 48, completed: 0,
  due: C.dateMin(1, 12), plannedDue: C.dateMin(1, 8), orderDate: C.NOW,
  readyAt: C.NOW, startOp: 0, route: 'housing', reports: []
});
const urgentOrders = baseOrders.concat([urgent]);
const urgentResult = C.scheduleAll(urgentOrders, {down: initialDown, leave: [], dailyHours: 20});

const failureResult = C.scheduleAll(baseOrders, {
  down: initialDown.concat([{resource: 'M03', start: C.NOW, end: C.NOW + 36 * 60, reason: '故障'}]),
  leave: [], dailyHours: 20
});
const leaveResult = C.scheduleAll(baseOrders, {
  down: initialDown,
  leave: [{resource: 'P01', start: C.NOW, end: C.NOW + 48 * 60, reason: '请假'}],
  dailyHours: 20
});

function scenario(baseResult, result) {
  const comparison = C.compareSchedules(baseResult, result);
  return {
    result: resultView(result),
    comparison: {
      changed: comparison.changed,
      machineChanges: comparison.machineChanges,
      startChanges: comparison.startChanges,
      impacts: comparison.impacts.map(item => ({
        orderKey: item.order.id,
        beforeCompletionAt: isoMinute(item.before),
        afterCompletionAt: isoMinute(item.after),
        deltaMinutes: item.delta,
        beforeLateMinutes: item.beforeLate,
        afterLateMinutes: item.afterLate
      }))
    }
  };
}

const golden = {
  source: 'virtual demo only',
  fixedNow: isoMinute(C.NOW),
  baseline: resultView(base),
  urgent: scenario(base, urgentResult),
  equipmentFailure: scenario(base, failureResult),
  personLeave: scenario(base, leaveResult)
};
fs.mkdirSync(path.dirname(output), {recursive: true});
fs.writeFileSync(output, JSON.stringify(golden, null, 2), 'utf8');
console.log(`Wrote ${output}`);
console.log(JSON.stringify(golden.baseline.metrics));
console.log('urgent', golden.urgent.comparison.changed, golden.urgent.comparison.machineChanges);
console.log('failure', golden.equipmentFailure.comparison.changed, golden.equipmentFailure.comparison.machineChanges);
console.log('leave', golden.personLeave.comparison.changed, golden.personLeave.comparison.machineChanges);
