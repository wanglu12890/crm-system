package com.company.crm.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.company.crm.dto.customer.CustomerListQuery;
import com.company.crm.mapper.CustomerMapper;
import com.company.crm.security.SecurityUser;
import com.company.crm.security.datascope.DataScopeContext;
import com.company.crm.security.datascope.DataScopeResolver;
import com.company.crm.security.datascope.DataScopeType;
import com.company.crm.utils.CustomerNumberGenerator;
import com.company.crm.vo.PageResultVO;
import com.company.crm.vo.customer.CustomerListVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerServiceImplTest {

    @Mock private CustomerMapper customerMapper;
    @Mock private com.company.crm.cache.CustomerBaseCache customerBaseCache;
    @Mock private DataScopeResolver dataScopeResolver;
    @Mock private CustomerNumberGenerator customerNumberGenerator;
    @InjectMocks private CustomerServiceImpl customerService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive())
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void shouldResolveAllScopeAndReturnMappedPage() {
        authenticate(1L);
        CustomerListQuery query = query(2, 10);
        DataScopeContext scope = new DataScopeContext(DataScopeType.ALL, 1L, null);
        when(dataScopeResolver.resolve(1L, "customer:list")).thenReturn(scope);
        Page<CustomerListVO> result = pageResult(2, 10, 21);
        when(customerMapper.selectCustomerPage(any(), eq(query), eq(scope))).thenReturn(result);

        PageResultVO<CustomerListVO> response = customerService.listCustomers(query);

        assertThat(response.page()).isEqualTo(2);
        assertThat(response.size()).isEqualTo(10);
        assertThat(response.total()).isEqualTo(21);
        assertThat(response.pages()).isEqualTo(3);
        assertThat(response.records()).hasSize(1);
    }

    @Test
    void shouldKeepOwnerFilterInsideResolvedDepartmentScope() {
        long managerId = 2107447193143648258L;
        long otherDepartmentOwnerId = 2107683040359124993L;
        authenticate(managerId);
        CustomerListQuery query = query(1, 20);
        query.setOwnerId(otherDepartmentOwnerId);
        DataScopeContext scope = new DataScopeContext(
                DataScopeType.DEPT, managerId, 2206070000000000001L
        );
        when(dataScopeResolver.resolve(managerId, "customer:list")).thenReturn(scope);
        when(customerMapper.selectCustomerPage(any(), eq(query), eq(scope)))
                .thenReturn(new Page<>(1, 20));

        customerService.listCustomers(query);

        verify(customerMapper).selectCustomerPage(any(), eq(query), eq(scope));
        assertThat(query.getOwnerId()).isEqualTo(otherDepartmentOwnerId);
    }

    @Test
    void shouldUseCurrentUserForSelfScope() {
        long staffId = 2107447512812527618L;
        authenticate(staffId);
        CustomerListQuery query = query(1, 20);
        DataScopeContext scope = new DataScopeContext(DataScopeType.SELF, staffId, null);
        when(dataScopeResolver.resolve(staffId, "customer:list")).thenReturn(scope);
        when(customerMapper.selectCustomerPage(any(), eq(query), eq(scope)))
                .thenReturn(new Page<>(1, 20));

        customerService.listCustomers(query);

        verify(dataScopeResolver).resolve(staffId, "customer:list");
        verify(customerMapper).selectCustomerPage(any(), eq(query), eq(scope));
    }

    @Test
    void detailUsesCurrentScopeAndConcealsInvisibleObjects() {
        authenticate(7L);
        for (DataScopeType type : List.of(DataScopeType.ALL, DataScopeType.DEPT, DataScopeType.SELF)) {
            var scope = new DataScopeContext(type, 7L, type == DataScopeType.DEPT ? 20L : null);
            when(dataScopeResolver.resolve(7L, "customer:list")).thenReturn(scope);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> customerService.getCustomerDetail(99L))
                .isInstanceOf(com.company.crm.exception.CustomerNotFoundException.class);
            verify(customerMapper).selectCustomerVisibility(99L, scope);
            org.mockito.Mockito.verifyNoInteractions(customerBaseCache);
        }
    }

    @Test
    void updateIsScopedVersionedAndRejectsRaces() {
        authenticate(7L);
        var scope = new DataScopeContext(DataScopeType.SELF, 7L, null);
        when(dataScopeResolver.resolve(7L, "customer:list")).thenReturn(scope);
        when(dataScopeResolver.resolve(7L, "customer:update")).thenReturn(scope);
        var dto = new com.company.crm.dto.customer.UpdateCustomerDTO();
        dto.setCustomerName(" Updated "); dto.setVersion(0);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> customerService.updateCustomer(9L, dto))
            .isInstanceOf(com.company.crm.exception.CustomerNotFoundException.class);
        org.mockito.Mockito.verify(customerMapper, org.mockito.Mockito.never()).updateCustomerDetails(any(), any(), any(), any(), any(), any());
        var detail = new com.company.crm.vo.customer.CustomerDetailVO("9", "N", "Old", "ENTERPRISE", null, null, null, null, null, null, null, null, "7", "Owner", "ACTIVE", null, null, null, 0);
        when(customerMapper.selectCustomerDetail(9L, scope)).thenReturn(detail);
        when(customerMapper.updateCustomerDetails(org.mockito.ArgumentMatchers.eq(9L), org.mockito.ArgumentMatchers.eq(dto), org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.eq(7L), any(), org.mockito.ArgumentMatchers.eq(scope))).thenReturn(1, 0);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        customerService.updateCustomer(9L, dto);
        assertThat(dto.getCustomerName()).isEqualTo("Updated");
        org.mockito.Mockito.verifyNoInteractions(customerBaseCache);
        var callbacks = org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
        assertThat(callbacks).hasSize(1);
        callbacks.forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
        verify(customerBaseCache).evict(9L);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> customerService.updateCustomer(9L, dto))
            .isInstanceOf(com.company.crm.exception.CustomerUpdateConflictException.class);
    }

    @Test
    void cacheHitStillChecksLiveScopeAndVersionAndStaleCacheReloads() {
        authenticate(7L);
        var scope = new DataScopeContext(DataScopeType.SELF, 7L, null);
        when(dataScopeResolver.resolve(7L, "customer:list")).thenReturn(scope);
        var fresh = new com.company.crm.vo.customer.CustomerDetailVO("9", "N", "Fresh", "ENTERPRISE", null, null, null, null, null, null, null, null, "7", "Owner", "ACTIVE", null, null, null, 2);
        when(customerMapper.selectCustomerVisibility(9L, scope)).thenReturn(new com.company.crm.dto.customer.CustomerVisibility("9",2,"7","Owner"));
        when(customerBaseCache.get(9L)).thenReturn(java.util.Optional.of(fresh));
        assertThat(customerService.getCustomerDetail(9L)).isEqualTo(fresh);
        org.mockito.Mockito.verify(customerMapper, org.mockito.Mockito.never()).selectCustomerDetail(any(), any());
        when(customerBaseCache.get(9L)).thenReturn(java.util.Optional.empty());
        when(customerMapper.selectCustomerDetail(9L, scope)).thenReturn(fresh);
        assertThat(customerService.getCustomerDetail(9L)).isEqualTo(fresh);
        verify(customerBaseCache).put(9L, fresh);
        var stale = new com.company.crm.vo.customer.CustomerDetailVO("9", "N", "Stale", "ENTERPRISE", null, null, null, null, null, null, null, null, "7", "Owner", "ACTIVE", null, null, null, 1);
        when(customerBaseCache.get(9L)).thenReturn(java.util.Optional.of(stale));
        assertThat(customerService.getCustomerDetail(9L)).isEqualTo(fresh);
        verify(customerBaseCache, org.mockito.Mockito.times(2)).put(9L, fresh);
        when(customerMapper.selectCustomerVisibility(9L, scope)).thenReturn(null);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> customerService.getCustomerDetail(9L))
            .isInstanceOf(com.company.crm.exception.CustomerNotFoundException.class);
        verify(customerBaseCache, org.mockito.Mockito.times(3)).get(9L);
    }

    @Test
    void transactionCommitEvictsButRollbackNeverEvicts() {
        authenticate(7L);
        var scope = new DataScopeContext(DataScopeType.SELF, 7L, null);
        when(dataScopeResolver.resolve(7L, "customer:list")).thenReturn(scope);
        when(dataScopeResolver.resolve(7L, "customer:update")).thenReturn(scope);
        var detail = new com.company.crm.vo.customer.CustomerDetailVO("9", "N", "Old", "ENTERPRISE", null, null, null, null, null, null, null, null, "7", "Owner", "ACTIVE", null, null, null, 0);
        when(customerMapper.selectCustomerDetail(9L, scope)).thenReturn(detail);
        when(customerMapper.updateCustomerDetails(any(), any(), any(), any(), any(), any())).thenReturn(1);
        var dto = new com.company.crm.dto.customer.UpdateCustomerDTO(); dto.setCustomerName("Updated"); dto.setVersion(0);
        var manager = new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
            protected Object doGetTransaction() { return new Object(); }
            protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {}
            protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {}
            protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) {}
        };
        var template = new org.springframework.transaction.support.TransactionTemplate(manager);
        template.executeWithoutResult(status -> {
            customerService.updateCustomer(9L, dto);
            org.mockito.Mockito.verifyNoInteractions(customerBaseCache);
            status.setRollbackOnly();
        });
        org.mockito.Mockito.verifyNoInteractions(customerBaseCache);
        template.executeWithoutResult(status -> {
            customerService.updateCustomer(9L, dto);
            org.mockito.Mockito.verifyNoInteractions(customerBaseCache);
        });
        verify(customerBaseCache).evict(9L);
    }

    private void authenticate(long userId) {
        SecurityUser principal = new SecurityUser(
                userId, "user", "password", "User", 1, 0,
                List.of(), List.of("customer:list"), List.of()
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    private CustomerListQuery query(long page, long size) {
        CustomerListQuery query = new CustomerListQuery();
        query.setPage(page);
        query.setSize(size);
        return query;
    }

    private Page<CustomerListVO> pageResult(long current, long size, long total) {
        Page<CustomerListVO> page = new Page<>(current, size, total);
        page.setRecords(List.of(new CustomerListVO(
                "2206100000000000002", "TEST-CUST-V1-002", "Customer",
                "ENTERPRISE", "B", "IT", "ACTIVE", "1", "Owner", LocalDateTime.now()
        )));
        return page;
    }
}
