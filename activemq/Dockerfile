FROM apache/activemq-classic:6.1.3

# Give every queue its own dead letter queue named DLQ.<queue>
# (e.g. order.created -> DLQ.order.created) instead of the shared ActiveMQ.DLQ.
RUN sed -i 's#<policyEntries>#<policyEntries><policyEntry queue="\&gt;"><deadLetterStrategy><individualDeadLetterStrategy queuePrefix="DLQ." useQueueForQueueMessages="true"/></deadLetterStrategy></policyEntry>#' /opt/apache-activemq/conf/activemq.xml \
 && grep -q individualDeadLetterStrategy /opt/apache-activemq/conf/activemq.xml
