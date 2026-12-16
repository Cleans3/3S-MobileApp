'use strict';
(function () {
  var token = new URLSearchParams(location.search).get('token') || '';
  var $ = function (id) { return document.getElementById(id); };
  var msg = $('msg');

  var TEXT = {
    RECOVERY_INVALID: 'Liên kết không hợp lệ hoặc đã hết hạn. Hãy đổi mật khẩu trong ứng dụng hoặc yêu cầu liên kết mới.',
    CODE_EXPIRED: 'Mã đã hết hạn. Hãy gửi lại mã.',
    MAIL_UNAVAILABLE: 'Chưa gửi được email. Hãy thử lại sau ít phút.',
    VALIDATION_FAILED: 'Thông tin chưa hợp lệ. Mã gồm 6 số, mật khẩu dài 8 đến 128 ký tự.',
    PASSWORD_TOO_WEAK: 'Mật khẩu quá yếu. Hãy chọn mật khẩu dài hơn, khó đoán hơn.'
  };

  function show(text, ok) {
    msg.textContent = text;
    msg.className = ok ? 'ok' : '';
    msg.hidden = false;
  }

  function post(path, body) {
    return fetch(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body),
      credentials: 'omit',
      cache: 'no-store'
    }).then(function (res) {
      if (res.ok) { return res.status === 204 ? {} : res.json(); }
      return res.json().catch(function () { return {}; }).then(function (p) {
        p.status = res.status;
        p.retryAfter = res.headers.get('Retry-After');
        throw p;
      });
    });
  }

  function explain(p) {
    if (p.code === 'CODE_INVALID') {
      return 'Mã không đúng.' + (typeof p.attemptsLeft === 'number' ? ' Còn ' + p.attemptsLeft + ' lần thử.' : '');
    }
    if (p.code === 'RATE_LIMITED') {
      return 'Bạn thao tác quá nhanh. Thử lại sau ' + (p.retryAfter || 'ít') + ' giây.';
    }
    if (p.code === 'PASSWORD_TOO_WEAK' && p.detail) {
      return TEXT.PASSWORD_TOO_WEAK + ' (' + p.detail + ')';
    }
    return TEXT[p.code] || 'Có lỗi xảy ra. Hãy thử lại.';
  }

  function busy(button, on) { button.disabled = on; }

  function sendCode(button) {
    msg.hidden = true;
    busy(button, true);
    post('/api/recovery/code', { token: token }).then(function (r) {
      $('step-send').hidden = true;
      $('step-reset').hidden = false;
      $('sent-to').textContent = 'Đã gửi mã tới ' + r.emailMasked + ' (hiệu lực ' + Math.round(r.expiresIn / 60) + ' phút).';
      $('code').focus();
    }).catch(function (p) { show(explain(p), false); }).then(function () { busy(button, false); });
  }

  if (!token) {
    $('step-send').hidden = true;
    show(TEXT.RECOVERY_INVALID, false);
    return;
  }

  $('send').addEventListener('click', function () { sendCode($('send')); });
  $('resend').addEventListener('click', function () { sendCode($('resend')); });

  $('step-reset').addEventListener('submit', function (ev) {
    ev.preventDefault();
    msg.hidden = true;
    if ($('pw1').value !== $('pw2').value) {
      show('Hai mật khẩu không giống nhau.', false);
      return;
    }
    var button = $('reset');
    busy(button, true);
    post('/api/recovery/complete', { token: token, code: $('code').value.trim(), newPassword: $('pw1').value }).then(function () {
      $('step-reset').hidden = true;
      $('step-done').hidden = false;
      msg.hidden = true;
      $('pw1').value = '';
      $('pw2').value = '';
    }).catch(function (p) { show(explain(p), false); }).then(function () { busy(button, false); });
  });
})();
