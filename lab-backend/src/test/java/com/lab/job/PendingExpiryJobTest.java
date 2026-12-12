package com.lab.job;

import com.lab.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import java.util.Arrays;
import java.util.Collections;
import static org.mockito.Mockito.*;

class PendingExpiryJobTest {
    @Test void skipsBusyScannerAndReleasesAfterQueryFailure() {
        RedissonClient redis=mock(RedissonClient.class);
        RLock lock=mock(RLock.class);
        when(redis.getLock("reservation:maintenance:pending")).thenReturn(lock);
        when(lock.tryLock()).thenReturn(false,true,true);
        ReservationService service=mock(ReservationService.class);
        when(service.findDuePendingExpiryIds(0L,100)).thenThrow(new IllegalStateException("temporary"))
            .thenReturn(Collections.singletonList(9L));
        ReservationMaintenanceJob job=new ReservationMaintenanceJob(service,redis);
        job.expirePending();
        verifyNoInteractions(service);
        verify(lock,never()).unlock();
        job.expirePending();
        job.expirePending();
        verify(lock,times(2)).unlock();
        verify(service).processPendingExpiry(9L);
    }

    @Test void perRecordFailureDoesNotStopOtherRecordsAndNextSweepRetries() {
        ReservationService service=mock(ReservationService.class);
        when(service.findDuePendingExpiryIds(0L,100)).thenReturn(Arrays.asList(1L,2L),Collections.singletonList(1L));
        doThrow(new IllegalStateException("temporary")).doNothing().when(service).processPendingExpiry(1L);
        RedissonClient redis=mock(RedissonClient.class);
        RLock lock=mock(RLock.class);
        when(redis.getLock(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        ReservationMaintenanceJob job=new ReservationMaintenanceJob(service,redis);
        job.expirePending();job.sweep();job.expirePending();job.sweep();
        verify(lock,times(6)).unlock();
        verify(service,times(2)).processPendingExpiry(1L);verify(service).processPendingExpiry(2L);
        verify(service,times(2)).findDueNoShowIds(0L,100);verify(service,times(2)).findFinishedEquipmentIds(0L,100);
    }
}
