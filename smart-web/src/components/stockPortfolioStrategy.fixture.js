// Fictional data for tests and isolated previews. Never imported by the application.
export function strategyFixture(overrides = {}) {
  return {
    id: 'fictional-strategy-1', generatedAt: '2026-10-08T12:00:00Z', asOf: '2026-10-08T11:59:00Z', source: 'IBKR', status: 'PARTIAL',
    settings: { riskProfile: 'BALANCED', reservePercent: 20, horizonMonths: 3, window: 60, concentrationCapPercent: 25, bandMultiplier: 1 },
    budgets: [
      { currency: 'USD', status: 'AVAILABLE', cashBalance: 10000, settledCash: 8000, availableFunds: 7500, reserveAmount: 2000, feeBuffer: 55, spendableBudget: 5445, allocatedAmount: 1900, remainingBudget: 3545, eligibleAssetValue: 11900, message: '' },
      { currency: 'CAD', status: 'UNKNOWN', cashBalance: null, settledCash: null, availableFunds: null, reserveAmount: null, feeBuffer: null, spendableBudget: null, allocatedAmount: 0, remainingBudget: null, eligibleAssetValue: null, message: '' }
    ],
    recommendations: [
      { key: 'PORTFOLIO:1001', contractId: 1001, symbol: 'DEMO', name: 'Fictional Demo Holdings', currency: 'USD', action: 'BUY_WATCH', reason: '历史收盘价位于区间下沿附近，按条件预算观察。', quantityOwned: 10, averageCost: 80, marketValue: 900, weightPercent: 7.563025, concentrationCapPercent: 25, lastClose: 90, lastDate: '2026-10-07', historyAsOf: '2026-10-08T11:58:00Z', mean: 100, lowerBand: 95, upperBand: 105, buyReferencePrice: 95, sellReferencePrice: 105, proposedQuantity: 20, proposedAmount: 1900, costReturnPercent: 12.5, allocationStatus: 'ALLOCATED', scenarios: { bear: 95, base: 100, bull: 105, bearReturnPercent: 5.555556, baseReturnPercent: 11.111111, bullReturnPercent: 16.666667, basis: 'HISTORICAL_BANDS' }, warnings: [] },
      { key: 'PORTFOLIO:1002', contractId: 1002, symbol: 'SAMPLE', name: 'Fictional Sample Fund', currency: 'USD', action: 'HOLD', reason: '当前价格位于历史区间内，继续观察。', quantityOwned: 5, averageCost: 180, marketValue: 1000, weightPercent: 8.403361, concentrationCapPercent: 25, lastClose: 200, lastDate: '2026-10-07', historyAsOf: '2026-10-08T11:58:00Z', mean: 200, lowerBand: 180, upperBand: 220, buyReferencePrice: 180, sellReferencePrice: 220, proposedQuantity: 0, proposedAmount: 0, costReturnPercent: 11.111111, allocationStatus: 'NOT_APPLICABLE', scenarios: { bear: 180, base: 200, bull: 220, bearReturnPercent: -10, baseReturnPercent: 0, bullReturnPercent: 10, basis: 'HISTORICAL_BANDS' }, warnings: [] },
      { key: 'PORTFOLIO:1003', contractId: 1003, symbol: 'CHECK', name: 'Fictional Data Review', currency: 'CAD', action: 'REVIEW', reason: '历史样本不足', quantityOwned: 7, averageCost: null, marketValue: null, weightPercent: null, concentrationCapPercent: 25, lastClose: null, lastDate: null, historyAsOf: null, mean: null, lowerBand: null, upperBand: null, buyReferencePrice: null, sellReferencePrice: null, proposedQuantity: 0, proposedAmount: 0, costReturnPercent: null, allocationStatus: 'NOT_APPLICABLE', scenarios: { bear: null, base: null, bull: null, basis: 'HISTORICAL_BANDS' }, warnings: ['历史样本不足'] }
    ],
    warnings: ['历史样本不足'], assumptions: [], summary: { buyCount: 1, sellCount: 0, holdCount: 1, reviewCount: 1 }, report: null,
    ...overrides
  }
}
