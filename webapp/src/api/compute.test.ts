import * as fc from 'fast-check';
import {
  getEnabledActions,
  isTerminateConfirmEnabled,
  ALL_STATES,
  InstanceState,
} from './compute';

describe('compute.ts', () => {
  describe('Property 7: getEnabledActions is deterministic by selected instance states', () => {
    test('RUNNING instances enable stop, reboot, terminate', () => {
      const actions = getEnabledActions(['RUNNING']);
      expect(actions.stop).toBe(true);
      expect(actions.reboot).toBe(true);
      expect(actions.terminate).toBe(true);
      expect(actions.start).toBe(false);
    });

    test('STOPPED instances enable start, terminate', () => {
      const actions = getEnabledActions(['STOPPED']);
      expect(actions.start).toBe(true);
      expect(actions.terminate).toBe(true);
      expect(actions.stop).toBe(false);
      expect(actions.reboot).toBe(false);
    });

    test('PENDING instances enable only terminate', () => {
      const actions = getEnabledActions(['PENDING']);
      expect(actions.terminate).toBe(true);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
    });

    test('STOPPING instances enable only terminate', () => {
      const actions = getEnabledActions(['STOPPING']);
      expect(actions.terminate).toBe(true);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
    });

    test('SHUTTING_DOWN instances enable only terminate', () => {
      const actions = getEnabledActions(['SHUTTING_DOWN']);
      expect(actions.terminate).toBe(true);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
    });

    test('TERMINATED instances disable all actions', () => {
      const actions = getEnabledActions(['TERMINATED']);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
      expect(actions.terminate).toBe(false);
    });

    test('empty selection disables all actions', () => {
      const actions = getEnabledActions([]);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
      expect(actions.terminate).toBe(false);
    });

    test('mixed non-terminated states enable only terminate', () => {
      const actions = getEnabledActions(['RUNNING', 'STOPPED']);
      expect(actions.terminate).toBe(true);
      expect(actions.stop).toBe(false);
      expect(actions.start).toBe(false);
      expect(actions.reboot).toBe(false);
    });

    test('Validates: Requirements 15.1, 15.2, 15.3, 15.4, 15.5, 15.6', () => {
      fc.assert(
        fc.property(
          fc.array(fc.constantFrom(...ALL_STATES), { minLength: 0, maxLength: 10 }),
          (states) => {
            const actions = getEnabledActions(states);

            // Empty selection
            if (states.length === 0) {
              expect(actions.stop).toBe(false);
              expect(actions.start).toBe(false);
              expect(actions.reboot).toBe(false);
              expect(actions.terminate).toBe(false);
              return;
            }

            const allTerminated = states.every((s) => s === 'TERMINATED');
            const allRunning = states.every((s) => s === 'RUNNING');
            const allStopped = states.every((s) => s === 'STOPPED');
            const allTransient = states.every(
              (s) => s === 'PENDING' || s === 'STOPPING' || s === 'SHUTTING_DOWN'
            );

            // All terminated
            if (allTerminated) {
              expect(actions.stop).toBe(false);
              expect(actions.start).toBe(false);
              expect(actions.reboot).toBe(false);
              expect(actions.terminate).toBe(false);
              return;
            }

            // All running
            if (allRunning) {
              expect(actions.stop).toBe(true);
              expect(actions.reboot).toBe(true);
              expect(actions.terminate).toBe(true);
              expect(actions.start).toBe(false);
              return;
            }

            // All stopped
            if (allStopped) {
              expect(actions.start).toBe(true);
              expect(actions.terminate).toBe(true);
              expect(actions.stop).toBe(false);
              expect(actions.reboot).toBe(false);
              return;
            }

            // All transient
            if (allTransient) {
              expect(actions.terminate).toBe(true);
              expect(actions.stop).toBe(false);
              expect(actions.start).toBe(false);
              expect(actions.reboot).toBe(false);
              return;
            }

            // Mixed non-terminated states
            expect(actions.terminate).toBe(true);
            expect(actions.stop).toBe(false);
            expect(actions.start).toBe(false);
            expect(actions.reboot).toBe(false);
          }
        ),
        { numRuns: 100 }
      );
    });
  });

  describe('Property 9: Terminate confirmation button disabled until correct text', () => {
    test('Validates: Requirement 14.3', () => {
      fc.assert(
        fc.property(fc.string(), (text) => {
          const enabled = isTerminateConfirmEnabled(text);
          expect(enabled).toBe(text === 'terminate');
        }),
        { numRuns: 100 }
      );
    });

    test('enabled only with exact "terminate" string', () => {
      expect(isTerminateConfirmEnabled('terminate')).toBe(true);
      expect(isTerminateConfirmEnabled('Terminate')).toBe(false);
      expect(isTerminateConfirmEnabled('TERMINATE')).toBe(false);
      expect(isTerminateConfirmEnabled('terminat')).toBe(false);
      expect(isTerminateConfirmEnabled('terminate ')).toBe(false);
      expect(isTerminateConfirmEnabled(' terminate')).toBe(false);
      expect(isTerminateConfirmEnabled('')).toBe(false);
    });
  });
});
