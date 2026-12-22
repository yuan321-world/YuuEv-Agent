package com.yuuev.service;

import com.yuuev.common.BizException;
import com.yuuev.common.ErrorCode;
import com.yuuev.dto.UpdateProfileRequest;
import com.yuuev.entity.SysUser;
import com.yuuev.mapper.SysUserMapper;
import com.yuuev.vo.UserProfileVO;
import org.springframework.stereotype.Service;

@Service
public class UserProfileService {

    private final SysUserMapper sysUserMapper;

    public UserProfileService(SysUserMapper sysUserMapper) {
        this.sysUserMapper = sysUserMapper;
    }

    public UserProfileVO getProfile(Long userId) {
        SysUser user = requireActiveUser(userId);
        return UserProfileVO.from(user);
    }

    public UserProfileVO updateProfile(Long userId, UpdateProfileRequest request) {
        SysUser user = requireActiveUser(userId);
        if (request.getNickname() != null && !request.getNickname().isBlank()) {
            user.setNickname(request.getNickname().trim());
        }
        if (request.getThemeMode() != null) {
            user.setThemeMode(request.getThemeMode());
        }
        if (request.getPreferenceText() != null) {
            user.setPreferenceText(request.getPreferenceText().trim());
        }
        sysUserMapper.updateById(user);
        return UserProfileVO.from(user);
    }

    private SysUser requireActiveUser(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getStatus() == null || user.getStatus() != 1) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "用户不存在或已禁用");
        }
        return user;
    }
}
