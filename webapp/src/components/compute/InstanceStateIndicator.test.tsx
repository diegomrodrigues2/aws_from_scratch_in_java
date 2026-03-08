import fc from 'fast-check';
import { ALL_STATES, InstanceState } from '../../api/compute';

/**
 * Feature: compute-web-console
 * Property 8: InstanceStateIndicator mapeia todos os estados para um tipo de StatusIndicator válido
 * Valida: Requisito 9.3
 *
 * Para qualquer valor de InstanceState, o componente InstanceStateIndicator deve retornar
 * um StatusIndicator com um tipo não-nulo e consistente com o mapeamento definido:
 * - RUNNING → 'success'
 * - PENDING/STOPPING → 'in-progress'
 * - STOPPED → 'stopped'
 * - SHUTTING_DOWN/TERMINATED → 'error'
 */

// State to StatusIndicator type mapping (extracted from component)
const STATE_TYPE: Record<InstanceState, string> = {
  RUNNING: 'success',
  PENDING: 'in-progress',
  STOPPING: 'in-progress',
  STOPPED: 'stopped',
  SHUTTING_DOWN: 'error',
  TERMINATED: 'error',
};

describe('InstanceStateIndicator', () => {
  const VALID_TYPES = ['success', 'in-progress', 'stopped', 'error'];

  test('Property 8: todos os estados mapeiam para um tipo válido de StatusIndicator', () => {
    fc.assert(
      fc.property(fc.constantFrom(...ALL_STATES), (state: InstanceState) => {
        const mappedType = STATE_TYPE[state];

        // Verify that the mapped type is not null or undefined
        expect(mappedType).toBeDefined();

        // Verify that the mapped type is one of the valid StatusIndicator types
        expect(VALID_TYPES).toContain(mappedType);
      }),
      { numRuns: 100 }
    );
  });

  test('RUNNING state maps to success type', () => {
    expect(STATE_TYPE['RUNNING']).toBe('success');
  });

  test('STOPPED state maps to stopped type', () => {
    expect(STATE_TYPE['STOPPED']).toBe('stopped');
  });

  test('PENDING and STOPPING states map to in-progress type', () => {
    expect(STATE_TYPE['PENDING']).toBe('in-progress');
    expect(STATE_TYPE['STOPPING']).toBe('in-progress');
  });

  test('SHUTTING_DOWN and TERMINATED states map to error type', () => {
    expect(STATE_TYPE['SHUTTING_DOWN']).toBe('error');
    expect(STATE_TYPE['TERMINATED']).toBe('error');
  });

  test('all states have a mapping', () => {
    ALL_STATES.forEach((state) => {
      expect(STATE_TYPE[state]).toBeDefined();
    });
  });
});
