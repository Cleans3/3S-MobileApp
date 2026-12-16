import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { emailResultText } from './GeneratedPasswordField';
import { IdentityBadge, MemberProfileRows } from './MemberProfileRows';

describe('member profile rows', () => {
  it('render a dash for null date of birth, CCCD and phone', () => {
    const html = renderToStaticMarkup(<MemberProfileRows detail={{ dateOfBirth: null, cccd: null, phone: null }} />);
    expect(html.match(/—/g)).toHaveLength(3);
    expect(html).not.toContain('null');
  });

  it('render the real values when they exist', () => {
    const html = renderToStaticMarkup(
      <MemberProfileRows detail={{ dateOfBirth: '2004-05-17', cccd: '079204000101', phone: '0912000101' }} />
    );
    expect(html).toContain('17/05/2004');
    expect(html).toContain('079204000101');
    expect(html).not.toContain('—');
  });
});

describe('identity badge', () => {
  it('shows only for an unverified member', () => {
    expect(renderToStaticMarkup(<IdentityBadge verified={false} />)).toContain('Chưa xác minh danh tính');
    expect(renderToStaticMarkup(<IdentityBadge verified />)).toBe('');
  });
});

describe('email result text', () => {
  it('says where the password went, or tells staff to hand it over', () => {
    expect(emailResultText('a@example.com', true)).toBe('Đã gửi mật khẩu tới a@example.com');
    expect(emailResultText('a@example.com', false)).toBe('Không gửi được email — hãy đưa mật khẩu cho người dùng');
  });
});
