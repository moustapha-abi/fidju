import { ridePaymentChannel, ridePaymentVehicleLabel } from './ride-format';

describe('ridePaymentChannel', () => {
  it('lit un canal absent ou nul selon le mode : CASH puis Wave et Orange Money', () => {
    expect(ridePaymentChannel({ method: 'CASH' })).toBe('CASH_COLLECTION');
    expect(ridePaymentChannel({ method: 'CASH', channel: null })).toBe('CASH_COLLECTION');
    expect(ridePaymentChannel({ method: 'WAVE' })).toBe('ONLINE_CHECKOUT');
    expect(ridePaymentChannel({ method: 'ORANGE_MONEY', channel: null })).toBe('ONLINE_CHECKOUT');
  });

  it('rend les trois canaux du contrat', () => {
    for (const channel of ['CASH_COLLECTION', 'ONLINE_CHECKOUT', 'MERCHANT_QR_DECLARATION']) {
      expect(ridePaymentChannel({ method: 'WAVE', channel })).toBe(channel);
    }
  });

  it('tolère une valeur inconnue', () => {
    expect(ridePaymentChannel({ method: 'WAVE', channel: 'CANAL_FUTUR' })).toBe('unknown');
  });
});

describe('ridePaymentVehicleLabel', () => {
  it('donne numéro de flotte et plaque, ou ce qui existe', () => {
    expect(ridePaymentVehicleLabel({ id: 'v', plateNumber: 'DEMO-ZG-02', fleetNumber: '02' })).toBe(
      '02 · DEMO-ZG-02',
    );
    expect(ridePaymentVehicleLabel({ id: 'v', plateNumber: 'DEMO-ZG-02' })).toBe('DEMO-ZG-02');
    expect(ridePaymentVehicleLabel(null)).toBe('');
  });
});
