const fs = require('fs');
const {createHash} = require('crypto');

const [input, output, interval = 'scenario'] = process.argv.slice(2);
if (!['scenario', 'measurement'].includes(interval)) throw new Error('Unknown profile interval');
if (!input || !output) throw new Error('Usage: node summarize-chart-jfr.cjs <jfr-print-json> <new-summary-json> [scenario|measurement]');
const bytes = fs.readFileSync(input);
const events = JSON.parse(bytes).recording.events;
const markers = events.filter(event => event.type === (interval === 'measurement' ? 'charts.Measurement' : 'charts.Scenario'));
if (!markers.length) throw new Error(`Missing charts.${interval === 'measurement' ? 'Measurement' : 'Scenario'} intervals`);

function aggregate(entries, key, weight) {
  const totals = new Map();
  for (const entry of entries) {
    const name = key(entry);
    totals.set(name, (totals.get(name) || 0) + weight(entry));
  }
  return [...totals].map(([name, value]) => ({name, value})).sort((a, b) => b.value - a.value);
}

const scenarios = markers.map(({values: marker}) => {
  const duration = /^PT([\d.]+)S$/.exec(marker.duration);
  if (!duration) throw new Error(`Unsupported duration ${marker.duration}`);
  const start = Date.parse(marker.startTime);
  const end = start + Number(duration[1]) * 1000;
  const selected = events.filter(event => {
    const timestamp = Date.parse(event.values.startTime);
    const thread = event.values.eventThread || event.values.sampledThread;
    return timestamp >= start && timestamp <= end && thread?.javaThreadId === marker.eventThread.javaThreadId;
  });
  const allocations = selected.filter(event => event.type === 'jdk.ObjectAllocationSample').map(event => event.values);
  const executions = selected.filter(event => event.type === 'jdk.ExecutionSample').map(event => event.values);
  const frame = value => value.stackTrace?.frames?.[0]?.method;
  const site = value => {
    const method = frame(value);
    return method ? `${method.type.name}.${method.name}` : '<no stack>';
  };
  const sampledAllocationWeight = allocations.reduce((sum, value) => sum + value.weight, 0);
  return {
    scenario: marker.scenario,
    duration: marker.duration,
    allocationSamples: allocations.length,
    sampledAllocationWeight,
    allocationClasses: aggregate(allocations, value => value.objectClass.name, value => value.weight).slice(0, 20),
    allocationSites: aggregate(allocations, site, value => value.weight).slice(0, 20),
    allocationFirstChartOrDateFrame: aggregate(allocations, value => {
      const method = value.stackTrace?.frames?.map(frame => frame.method).find(method =>
        /^(space\/kscience\/maps\/charts|java\/time|kotlin\/time)/.test(method.type.name));
      return method ? `${method.type.name}.${method.name}` : '<outside captured chart/date frames>';
    }, value => value.weight).slice(0, 20),
    executionSamples: executions.length,
    executionTopFrames: aggregate(executions, site, () => 1).slice(0, 20),
    executionFirstChartOrDateFrame: aggregate(executions, value => {
      const method = value.stackTrace?.frames?.map(frame => frame.method).find(method =>
        /^(space\/kscience\/maps\/charts|java\/time|kotlin\/time)/.test(method.type.name));
      return method ? `${method.type.name}.${method.name}` : '<outside captured chart/date frames>';
    }, () => 1).slice(0, 20),
    executionMetadataAncestors: executions.filter(value => value.stackTrace?.frames?.some(({method}) =>
      /^(space\/kscience\/dataforge\/meta|space\/kscience\/plotly\/models\/TraceValues)/.test(method.type.name))).length,
    executionTruncatedStacks: executions.filter(value => value.stackTrace?.truncated).length,
    executionMaximumFrames: Math.max(0, ...executions.map(value => value.stackTrace?.frames?.length || 0)),
  };
});

const result = {
  inputSha256: createHash('sha256').update(bytes).digest('hex'),
  interval,
  note: `One instrumented JVM, ${interval === 'measurement' ? 'measurement interval only' : 'scenario interval (warm-up plus measurement)'}, scenario thread only. Allocation weights are sampled estimates, not object counts or exact B/op. Millisecond timestamp filtering can include boundary samples. Truncated stacks and JFR overhead limit attribution; not a paired timing result.`,
  scenarios,
};
fs.writeFileSync(output, JSON.stringify(result, null, 2) + '\n', {flag: 'wx'});
console.log(JSON.stringify(scenarios.map(({scenario, allocationSamples, executionSamples}) => ({scenario, allocationSamples, executionSamples}))));
