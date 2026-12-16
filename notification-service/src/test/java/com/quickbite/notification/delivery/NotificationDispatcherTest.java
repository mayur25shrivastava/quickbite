package com.quickbite.notification.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.notification.config.NotificationProperties;
import com.quickbite.notification.store.Channel;
import com.quickbite.notification.store.Notification;
import com.quickbite.notification.store.NotificationStatus;
import com.quickbite.notification.store.NotificationStore;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class NotificationDispatcherTest {

    private static class PassThroughTx extends TransactionTemplate {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    }

    /** A channel that records what it was asked to send and can be told to fail. */
    private static class FakeChannel implements NotificationChannel {
        final Channel channel;
        final List<UUID> sent = new ArrayList<>();
        boolean failing;

        FakeChannel(Channel channel) {
            this.channel = channel;
        }

        @Override
        public Channel channel() {
            return channel;
        }

        @Override
        public void send(Notification notification) {
            if (failing) {
                throw new ChannelException("provider down");
            }
            sent.add(notification.id());
        }
    }

    @Mock
    private NotificationStore store;

    private final FakeChannel email = new FakeChannel(Channel.EMAIL);
    private final FakeChannel push = new FakeChannel(Channel.PUSH);
    private NotificationDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        dispatcher = new NotificationDispatcher(store, List.of(email, push), new PassThroughTx(),
                new NotificationProperties(1000, 50, 3));
    }

    private static Notification pending(Channel channel, int attempts) {
        return new Notification(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "ORDER_CONFIRMED", channel,
                "t", "b", NotificationStatus.PENDING, attempts, Instant.now(), null);
    }

    @Test
    void sendsEachPendingNotificationThroughItsChannelAndMarksItSent() {
        Notification a = pending(Channel.EMAIL, 0);
        Notification b = pending(Channel.PUSH, 0);
        when(store.lockPending(50)).thenReturn(List.of(a, b));

        int sent = dispatcher.dispatchPending();

        assertThat(sent).isEqualTo(2);
        assertThat(email.sent).containsExactly(a.id());
        assertThat(push.sent).containsExactly(b.id());
        verify(store).markSent(eq(a.id()), any());
        verify(store).markSent(eq(b.id()), any());
    }

    @Test
    void aFailingChannelKeepsTheNotificationPendingForALaterRun() {
        email.failing = true;
        Notification a = pending(Channel.EMAIL, 0);
        when(store.lockPending(50)).thenReturn(List.of(a));

        int sent = dispatcher.dispatchPending();

        assertThat(sent).isZero();
        verify(store).markAttemptFailed(eq(a.id()), eq("provider down"), eq(false));
        verify(store, never()).markSent(any(), any());
    }

    @Test
    void afterTheLastAttemptTheNotificationIsGivenUp() {
        email.failing = true;
        Notification a = pending(Channel.EMAIL, 2);   // this will be attempt 3 of 3
        when(store.lockPending(50)).thenReturn(List.of(a));

        dispatcher.dispatchPending();

        verify(store).markAttemptFailed(eq(a.id()), anyString(), eq(true));
    }

    @Test
    void oneFailingChannelDoesNotStopTheOthers() {
        email.failing = true;
        Notification a = pending(Channel.EMAIL, 0);
        Notification b = pending(Channel.PUSH, 0);
        when(store.lockPending(50)).thenReturn(List.of(a, b));

        int sent = dispatcher.dispatchPending();

        assertThat(sent).isEqualTo(1);
        assertThat(push.sent).containsExactly(b.id());
        verify(store).markAttemptFailed(eq(a.id()), anyString(), anyBoolean());
    }

    @Test
    void nothingPendingMeansNothingHappens() {
        when(store.lockPending(50)).thenReturn(List.of());

        assertThat(dispatcher.dispatchPending()).isZero();
    }
}
